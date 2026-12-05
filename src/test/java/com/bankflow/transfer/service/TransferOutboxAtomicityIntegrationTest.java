package com.bankflow.transfer.service;

import com.bankflow.account.entity.AccountEntity;
import com.bankflow.account.enums.AccountStatus;
import com.bankflow.account.repository.AccountRepository;
import com.bankflow.security.CurrentUserService;
import com.bankflow.transfer.dto.CreateTransferRequest;
import com.bankflow.transfer.dto.TransferResponse;
import com.bankflow.transfer.enums.Currency;
import com.bankflow.transfer.enums.TransferStatus;
import com.bankflow.transfer.event.TransferCompletedEvent;
import com.bankflow.user.entity.UserEntity;
import com.bankflow.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

@SpringBootTest
class TransferOutboxAtomicityIntegrationTest {

    @Autowired
    private TransferService transferService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private CurrentUserService currentUserService;

    @MockitoSpyBean
    private ObjectMapper objectMapper;

    private Long userId;
    private Long senderId;
    private Long receiverId;

    private static final BigDecimal INITIAL_BALANCE =
            new BigDecimal("5000000");

    private static final BigDecimal TRANSFER_AMOUNT =
            new BigDecimal("500000");

    @BeforeEach
    void setUp() {

        String suffix = UUID.randomUUID()
                .toString()
                .substring(0, 8);

        UserEntity user = userRepository.save(
                new UserEntity(
                        "Outbox Atomicity User",
                        "outbox-" + suffix + "@test.com"
                )
        );

        userId = user.getId();

        AccountEntity sender = accountRepository.save(
                new AccountEntity(
                        user,
                        "OUTBOX-FROM-" + suffix,
                        INITIAL_BALANCE,
                        AccountStatus.ACTIVE
                )
        );

        senderId = sender.getId();

        AccountEntity receiver = accountRepository.save(
                new AccountEntity(
                        user,
                        "OUTBOX-TO-" + suffix,
                        INITIAL_BALANCE,
                        AccountStatus.ACTIVE
                )
        );

        receiverId = receiver.getId();

        when(currentUserService.getCurrentUserId())
                .thenReturn(userId);
    }

    @Test
    void createTransfer_shouldCommitTransferAndOutbox_whenSuccessful() {

        CreateTransferRequest request = createRequest();

        TransferResponse response =
                transferService.createTransfer(request);

        assertNotNull(response.id());

        assertEquals(
                TransferStatus.COMPLETED,
                response.status()
        );

        assertSuccessfulDatabaseState();

        String status = jdbcTemplate.queryForObject(
                """
                        SELECT status
                        FROM outbox_events
                        WHERE aggregate_id = ?
                          AND aggregate_type = 'TRANSFER'
                          AND event_type = 'TransferCompleted'
                        """,
                String.class,
                response.id()
        );

        assertEquals("PENDING", status);

        String payload = jdbcTemplate.queryForObject(
                """
                        SELECT payload::text
                        FROM outbox_events
                        WHERE aggregate_id = ?
                          AND aggregate_type = 'TRANSFER'
                          AND event_type = 'TransferCompleted'
                        """,
                String.class,
                response.id()
        );

        assertNotNull(payload);

        JsonNode json = objectMapper.readTree(payload);

        assertTrue(json.isObject());

        assertEquals(
                response.id().longValue(),
                json.get("transferId").longValue()
        );

        assertEquals(
                senderId.longValue(),
                json.get("fromAccountId").longValue()
        );

        assertEquals(
                receiverId.longValue(),
                json.get("toAccountId").longValue()
        );

        assertEquals(
                0,
                TRANSFER_AMOUNT.compareTo(
                        json.get("amount").decimalValue()
                )
        );

        assertEquals(
                "VND",
                json.get("currency").asString()
        );
    }

    @Test
    void createTransfer_shouldRollbackEverything_whenOutboxInsertFails() {

        CreateTransferRequest request = createRequest();

        doReturn("[]")
                .when(objectMapper)
                .writeValueAsString(
                        any(TransferCompletedEvent.class)
                );

        RuntimeException exception = assertThrows(
                RuntimeException.class,
                () -> transferService.createTransfer(request)
        );

        Throwable rootCause =
                NestedExceptionUtils.getMostSpecificCause(
                        exception
                );

        SQLException sqlException = assertInstanceOf(
                SQLException.class,
                rootCause
        );

        assertEquals(
                "23514",
                sqlException.getSQLState()
        );

        assertTrue(
                sqlException.getMessage()
                        .contains("chk_outbox_payload_object")
        );

        assertRolledBackDatabaseState();
    }

    @Test
    void createTransfer_shouldRollbackOutbox_whenOuterTransactionFailsAfterInsert() {

        CreateTransferRequest request = createRequest();

        TransactionTemplate transactionTemplate =
                new TransactionTemplate(transactionManager);

        IllegalStateException expectedException =
                new IllegalStateException(
                        "Simulated late transaction failure"
                );

        IllegalStateException actualException =
                assertThrows(
                        IllegalStateException.class,
                        () -> transactionTemplate.executeWithoutResult(
                                transactionStatus -> {

                                    TransferResponse response =
                                            transferService.createTransfer(
                                                    request
                                            );

                                    assertNotNull(response.id());

                                    entityManager.flush();

                                    assertSuccessfulDatabaseState();

                                    Long eventCount =
                                            jdbcTemplate.queryForObject(
                                                    """
                                                            SELECT COUNT(*)
                                                            FROM outbox_events
                                                            WHERE aggregate_id = ?
                                                              AND aggregate_type = 'TRANSFER'
                                                              AND event_type = 'TransferCompleted'
                                                            """,
                                                    Long.class,
                                                    response.id()
                                            );

                                    assertEquals(1L, eventCount);

                                    throw expectedException;
                                }
                        )
                );

        assertSame(
                expectedException,
                actualException
        );

        assertRolledBackDatabaseState();
    }

    private CreateTransferRequest createRequest() {

        return new CreateTransferRequest(
                senderId,
                receiverId,
                TRANSFER_AMOUNT,
                Currency.VND
        );
    }

    private void assertSuccessfulDatabaseState() {

        assertBalance(
                senderId,
                new BigDecimal("4500000")
        );

        assertBalance(
                receiverId,
                new BigDecimal("5500000")
        );

        assertEquals(1L, countTransfers());
        assertEquals(2L, countLedgerEntries());
        assertEquals(1L, countOutboxEvents());
    }

    private void assertRolledBackDatabaseState() {

        assertBalance(
                senderId,
                INITIAL_BALANCE
        );

        assertBalance(
                receiverId,
                INITIAL_BALANCE
        );

        assertEquals(0L, countTransfers());
        assertEquals(0L, countLedgerEntries());
        assertEquals(0L, countOutboxEvents());
    }

    private void assertBalance(
            Long accountId,
            BigDecimal expectedBalance
    ) {

        BigDecimal actualBalance =
                jdbcTemplate.queryForObject(
                        """
                                SELECT balance
                                FROM accounts
                                WHERE id = ?
                                """,
                        BigDecimal.class,
                        accountId
                );

        assertNotNull(actualBalance);

        assertEquals(
                0,
                expectedBalance.compareTo(actualBalance)
        );
    }

    private long countTransfers() {

        return jdbcTemplate.queryForObject(
                """
                        SELECT COUNT(*)
                        FROM transfers
                        WHERE from_account_id = ?
                          AND to_account_id = ?
                        """,
                Long.class,
                senderId,
                receiverId
        );
    }

    private long countLedgerEntries() {

        return jdbcTemplate.queryForObject(
                """
                        SELECT COUNT(*)
                        FROM ledger_entries
                        WHERE account_id IN (?, ?)
                        """,
                Long.class,
                senderId,
                receiverId
        );
    }

    private long countOutboxEvents() {

        return jdbcTemplate.queryForObject(
                """
                        SELECT COUNT(*)
                        FROM outbox_events
                        WHERE aggregate_type = 'TRANSFER'
                          AND event_type = 'TransferCompleted'
                          AND payload ->> 'fromAccountId' = ?
                          AND payload ->> 'toAccountId' = ?
                        """,
                Long.class,
                senderId.toString(),
                receiverId.toString()
        );
    }

    @AfterEach
    void cleanUp() {

        if (senderId != null && receiverId != null) {

            jdbcTemplate.update(
                    """
                            DELETE FROM outbox_events
                            WHERE aggregate_type = 'TRANSFER'
                              AND (
                                  aggregate_id IN (
                                      SELECT id
                                      FROM transfers
                                      WHERE from_account_id = ?
                                        AND to_account_id = ?
                                  )
                                  OR (
                                      payload ->> 'fromAccountId' = ?
                                      AND payload ->> 'toAccountId' = ?
                                  )
                              )
                            """,
                    senderId,
                    receiverId,
                    senderId.toString(),
                    receiverId.toString()
            );

            jdbcTemplate.update(
                    """
                            DELETE FROM ledger_entries
                            WHERE account_id IN (?, ?)
                            """,
                    senderId,
                    receiverId
            );

            jdbcTemplate.update(
                    """
                            DELETE FROM transfers
                            WHERE from_account_id = ?
                              AND to_account_id = ?
                            """,
                    senderId,
                    receiverId
            );
        }

        if (senderId != null) {
            accountRepository.deleteById(senderId);
        }

        if (receiverId != null) {
            accountRepository.deleteById(receiverId);
        }

        if (userId != null) {
            userRepository.deleteById(userId);
        }
    }
}
