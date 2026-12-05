package com.bankflow.transfer.idempotency;

import com.bankflow.account.entity.AccountEntity;
import com.bankflow.account.enums.AccountStatus;
import com.bankflow.account.repository.AccountRepository;
import com.bankflow.common.exception.IdempotencyConflictException;
import com.bankflow.ledger.repository.LedgerEntryRepository;
import com.bankflow.transfer.dto.CreateTransferRequest;
import com.bankflow.transfer.dto.TransferResponse;
import com.bankflow.transfer.entity.IdempotencyRecordEntity;
import com.bankflow.transfer.entity.TransferEntity;
import com.bankflow.transfer.enums.Currency;
import com.bankflow.transfer.repository.IdempotencyRecordRepository;
import com.bankflow.transfer.repository.TransferRepository;
import com.bankflow.transfer.service.IdempotencyTransferService;
import com.bankflow.transfer.service.TransferService;
import com.bankflow.user.entity.UserEntity;
import com.bankflow.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
public class IdempotencyIntegrationTest {

    @Autowired
    private TransferService transferService;

    @Autowired
    private IdempotencyTransferService idempotencyTransferService;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    @Autowired
    private TransferRepository transferRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UserEntity sender;
    private UserEntity receiver;

    private AccountEntity accountA;
    private AccountEntity accountB;

    private static final String IDEMPOTENCY_KEY = "abc123def456";

    private static final BigDecimal SENDER_INITIAL_BALANCE =
            new BigDecimal("5000000");

    private static final BigDecimal RECEIVER_INITIAL_BALANCE =
            new BigDecimal("1000000");

    private static final BigDecimal TRANSFER_AMOUNT =
            new BigDecimal("1000000");

    @BeforeEach
    void setUp() {

        String suffix = UUID.randomUUID()
                .toString()
                .substring(0, 8);

        sender = userRepository.save(
                new UserEntity(
                        "Idempotency Sender",
                        "idempotency-sender-" + suffix + "@test.com"
                )
        );

        receiver = userRepository.save(
                new UserEntity(
                        "Idempotency Receiver",
                        "idempotency-receiver-" + suffix + "@test.com"
                )
        );

        accountA = accountRepository.save(
                new AccountEntity(
                        sender,
                        "IDEMP-SENDER-" + suffix,
                        SENDER_INITIAL_BALANCE,
                        AccountStatus.ACTIVE
                )
        );

        accountB = accountRepository.save(
                new AccountEntity(
                        receiver,
                        "IDEMP-RECEIVER-" + suffix,
                        RECEIVER_INITIAL_BALANCE,
                        AccountStatus.ACTIVE
                )
        );

        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                sender.getId().toString(),
                                null,
                                List.of(
                                        new SimpleGrantedAuthority(
                                                "ROLE_USER"
                                        )
                                )
                        )
                );
    }

    @Test
    void duplicateRequest_withoutIdempotencyKey_shouldCreateTwoTransfers() {

        CreateTransferRequest request =
                createRequest(TRANSFER_AMOUNT);

        Long firstTransferId =
                transferService.createTransfer(request).id();

        Long secondTransferId =
                transferService.createTransfer(request).id();

        assertNotNull(firstTransferId);
        assertNotNull(secondTransferId);

        assertNotEquals(
                firstTransferId,
                secondTransferId
        );

        List<TransferEntity> transfers =
                transferRepository.findByFromAccount_Id(
                        accountA.getId()
                );

        assertEquals(2, transfers.size());

        List<Long> transferIds = transfers.stream()
                .map(TransferEntity::getId)
                .toList();

        assertTrue(
                transferIds.containsAll(
                        List.of(
                                firstTransferId,
                                secondTransferId
                        )
                )
        );

        assertBalances(
                new BigDecimal("3000000"),
                new BigDecimal("3000000")
        );

        assertEquals(
                2,
                ledgerEntryRepository.findByTransferId(
                        firstTransferId
                ).size()
        );

        assertEquals(
                2,
                ledgerEntryRepository.findByTransferId(
                        secondTransferId
                ).size()
        );

        assertEquals(
                1L,
                countOutboxEvents(firstTransferId)
        );

        assertEquals(
                1L,
                countOutboxEvents(secondTransferId)
        );

        assertEquals(
                2L,
                countOutboxEventsForAccounts()
        );

        UUID firstEventId =
                findOutboxEventId(firstTransferId);

        UUID secondEventId =
                findOutboxEventId(secondTransferId);

        assertNotNull(firstEventId);
        assertNotNull(secondEventId);

        assertNotEquals(
                firstEventId,
                secondEventId
        );
    }

    @Test
    void sameKeyAndSamePayload_shouldCreateOnlyOneTransfer() {

        CreateTransferRequest request =
                createRequest(TRANSFER_AMOUNT);

        TransferResponse firstResponse =
                idempotencyTransferService.create(
                        request,
                        IDEMPOTENCY_KEY
                );

        assertNotNull(firstResponse.id());

        assertEquals(
                1L,
                countOutboxEvents(firstResponse.id())
        );

        assertEquals(
                1L,
                countOutboxEventsForAccounts()
        );

        UUID firstEventId =
                findOutboxEventId(firstResponse.id());

        assertNotNull(firstEventId);

        TransferResponse secondResponse =
                idempotencyTransferService.create(
                        request,
                        IDEMPOTENCY_KEY
                );

        assertEquals(
                firstResponse.id(),
                secondResponse.id()
        );

        List<TransferEntity> transfers =
                transferRepository.findByFromAccount_Id(
                        accountA.getId()
                );

        assertEquals(1, transfers.size());

        assertEquals(
                firstResponse.id(),
                transfers.getFirst().getId()
        );

        assertIdempotencyRecord(firstResponse.id());

        assertBalances(
                new BigDecimal("4000000"),
                new BigDecimal("2000000")
        );

        assertEquals(
                2,
                ledgerEntryRepository.findByTransferId(
                        firstResponse.id()
                ).size()
        );

        assertEquals(
                1L,
                countOutboxEvents(secondResponse.id())
        );

        assertEquals(
                1L,
                countOutboxEventsForAccounts()
        );

        UUID secondEventId =
                findOutboxEventId(secondResponse.id());

        assertEquals(
                firstEventId,
                secondEventId
        );
    }

    @Test
    void sameKeyWithDifferentPayload_shouldThrowConflict() {

        CreateTransferRequest firstRequest =
                createRequest(TRANSFER_AMOUNT);

        CreateTransferRequest secondRequest =
                createRequest(
                        new BigDecimal("2000000")
                );

        TransferResponse firstResponse =
                idempotencyTransferService.create(
                        firstRequest,
                        IDEMPOTENCY_KEY
                );

        assertNotNull(firstResponse.id());

        assertEquals(
                1L,
                countOutboxEvents(firstResponse.id())
        );

        UUID firstEventId =
                findOutboxEventId(firstResponse.id());

        assertNotNull(firstEventId);

        assertThrows(
                IdempotencyConflictException.class,
                () -> idempotencyTransferService.create(
                        secondRequest,
                        IDEMPOTENCY_KEY
                )
        );

        List<TransferEntity> transfers =
                transferRepository.findByFromAccount_Id(
                        accountA.getId()
                );

        assertEquals(1, transfers.size());

        assertEquals(
                firstResponse.id(),
                transfers.getFirst().getId()
        );

        assertBalances(
                new BigDecimal("4000000"),
                new BigDecimal("2000000")
        );

        assertIdempotencyRecord(firstResponse.id());

        assertEquals(
                2,
                ledgerEntryRepository.findByTransferId(
                        firstResponse.id()
                ).size()
        );

        assertEquals(
                1L,
                countOutboxEvents(firstResponse.id())
        );

        assertEquals(
                1L,
                countOutboxEventsForAccounts()
        );

        assertEquals(
                firstEventId,
                findOutboxEventId(firstResponse.id())
        );
    }

    private CreateTransferRequest createRequest(
            BigDecimal amount
    ) {
        return new CreateTransferRequest(
                accountA.getId(),
                accountB.getId(),
                amount,
                Currency.VND
        );
    }

    private void assertBalances(
            BigDecimal expectedBalanceA,
            BigDecimal expectedBalanceB
    ) {

        BigDecimal balanceA =
                accountRepository.findById(
                                accountA.getId()
                        )
                        .orElseThrow()
                        .getBalance();

        BigDecimal balanceB =
                accountRepository.findById(
                                accountB.getId()
                        )
                        .orElseThrow()
                        .getBalance();

        assertEquals(
                0,
                expectedBalanceA.compareTo(balanceA)
        );

        assertEquals(
                0,
                expectedBalanceB.compareTo(balanceB)
        );

        BigDecimal expectedTotal =
                SENDER_INITIAL_BALANCE.add(
                        RECEIVER_INITIAL_BALANCE
                );

        assertEquals(
                0,
                expectedTotal.compareTo(
                        balanceA.add(balanceB)
                )
        );
    }

    private void assertIdempotencyRecord(Long transferId) {

        IdempotencyRecordEntity record =
                idempotencyRecordRepository
                        .findByUser_IdAndIdempotencyKey(
                                sender.getId(),
                                IDEMPOTENCY_KEY
                        )
                        .orElseThrow();

        assertEquals(
                transferId,
                record.getTransfer().getId()
        );

        assertEquals(
                IDEMPOTENCY_KEY,
                record.getIdempotencyKey()
        );

        Long recordCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM idempotency_records
                WHERE user_id = ?
                  AND idempotency_key = ?
                """,
                Long.class,
                sender.getId(),
                IDEMPOTENCY_KEY
        );

        assertEquals(1L, recordCount);
    }

    private long countOutboxEvents(Long transferId) {

        return jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM outbox_events
                WHERE aggregate_id = ?
                  AND aggregate_type = 'TRANSFER'
                  AND event_type = 'TransferCompleted'
                """,
                Long.class,
                transferId
        );
    }

    private long countOutboxEventsForAccounts() {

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
                accountA.getId().toString(),
                accountB.getId().toString()
        );
    }

    private UUID findOutboxEventId(Long transferId) {

        return jdbcTemplate.queryForObject(
                """
                SELECT id
                FROM outbox_events
                WHERE aggregate_id = ?
                  AND aggregate_type = 'TRANSFER'
                  AND event_type = 'TransferCompleted'
                """,
                UUID.class,
                transferId
        );
    }

    @AfterEach
    void cleanUp() {

        SecurityContextHolder.clearContext();

        if (sender != null) {

            idempotencyRecordRepository
                    .findByUser_IdAndIdempotencyKey(
                            sender.getId(),
                            IDEMPOTENCY_KEY
                    )
                    .ifPresent(
                            idempotencyRecordRepository::delete
                    );
        }

        if (accountA != null && accountB != null) {

            jdbcTemplate.update(
                    """
                    DELETE FROM outbox_events
                    WHERE aggregate_type = 'TRANSFER'
                      AND (
                          aggregate_id IN (
                              SELECT id
                              FROM transfers
                              WHERE from_account_id = ?
                          )
                          OR (
                              payload ->> 'fromAccountId' = ?
                              AND payload ->> 'toAccountId' = ?
                          )
                      )
                    """,
                    accountA.getId(),
                    accountA.getId().toString(),
                    accountB.getId().toString()
            );
        }

        if (accountA != null) {

            List<TransferEntity> transfers =
                    transferRepository.findByFromAccount_Id(
                            accountA.getId()
                    );

            for (TransferEntity transfer : transfers) {

                ledgerEntryRepository.deleteAll(
                        ledgerEntryRepository.findByTransferId(
                                transfer.getId()
                        )
                );
            }

            transferRepository.deleteAll(transfers);

            accountRepository.deleteById(
                    accountA.getId()
            );
        }

        if (accountB != null) {

            accountRepository.deleteById(
                    accountB.getId()
            );
        }

        if (sender != null) {

            userRepository.deleteById(
                    sender.getId()
            );
        }

        if (receiver != null) {

            userRepository.deleteById(
                    receiver.getId()
            );
        }
    }
}