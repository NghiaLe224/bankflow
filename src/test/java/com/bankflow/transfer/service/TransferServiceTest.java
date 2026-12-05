package com.bankflow.transfer.service;

import com.bankflow.account.entity.AccountEntity;
import com.bankflow.account.enums.AccountStatus;
import com.bankflow.account.repository.AccountRepository;
import com.bankflow.common.exception.AccountNotFoundException;
import com.bankflow.common.exception.InvalidTransferException;
import com.bankflow.common.exception.TransferNotFoundException;
import com.bankflow.ledger.service.LedgerService;
import com.bankflow.outbox.service.OutboxService;
import com.bankflow.security.CurrentUserService;
import com.bankflow.security.exception.ForbiddenOperationException;
import com.bankflow.transfer.dto.CreateTransferRequest;
import com.bankflow.transfer.dto.TransferResponse;
import com.bankflow.transfer.entity.TransferEntity;
import com.bankflow.transfer.enums.Currency;
import com.bankflow.transfer.enums.TransferStatus;
import com.bankflow.transfer.event.TransferCompletedEvent;
import com.bankflow.transfer.mapper.TransferMapper;
import com.bankflow.transfer.repository.TransferRepository;
import com.bankflow.transfer.security.TransferAuthorizationPolicy;
import com.bankflow.user.entity.UserEntity;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TransferServiceTest {

    @Mock
    private TransferRepository transferRepository;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private EntityManager entityManager;

    @Mock
    private TransferMapper transferMapper;

    @Mock
    private LedgerService ledgerService;

    @Mock
    private CurrentUserService currentUserService;

    @Mock
    private TransferAuthorizationPolicy transferAuthorizationPolicy;

    @Mock
    private OutboxService outboxService;

    @InjectMocks
    private TransferService transferService;

    // =====================================================
    // CREATE TRANSFER
    // =====================================================

    @Test
    void createTransfer_shouldCompleteTransferAndCreateLedger_whenRequestIsValid() {

        // Arrange
        AccountEntity fromAccount = createAccount(
                1L,
                10L,
                "FROM-001",
                "5000000"
        );

        AccountEntity toAccount = createAccount(
                2L,
                20L,
                "TO-001",
                "5000000"
        );

        CreateTransferRequest request =
                new CreateTransferRequest(
                        1L,
                        2L,
                        new BigDecimal("500000"),
                        Currency.VND
                );

        stubTransferCreation(fromAccount, toAccount);

        TransferResponse expectedResponse =
                new TransferResponse(
                        100L,
                        1L,
                        2L,
                        request.amount(),
                        Currency.VND,
                        TransferStatus.COMPLETED,
                        LocalDateTime.now()
                );

        when(transferMapper.toResponse(
                any(TransferEntity.class)
        )).thenReturn(expectedResponse);

        // Act
        TransferResponse result =
                transferService.createTransfer(request);

        // Assert
        ArgumentCaptor<TransferEntity> transferCaptor =
                ArgumentCaptor.forClass(TransferEntity.class);

        verify(transferRepository)
                .saveAndFlush(transferCaptor.capture());

        TransferEntity transfer =
                transferCaptor.getValue();

        assertEquals(100L, transfer.getId());
        assertSame(fromAccount, transfer.getFromAccount());
        assertSame(toAccount, transfer.getToAccount());

        assertEquals(
                0,
                request.amount().compareTo(transfer.getAmount())
        );

        assertEquals(
                request.currency(),
                transfer.getCurrency()
        );

        assertEquals(
                TransferStatus.COMPLETED,
                transfer.getStatus()
        );

        assertEquals(
                0,
                fromAccount.getBalance().compareTo(
                        new BigDecimal("4500000")
                )
        );

        assertEquals(
                0,
                toAccount.getBalance().compareTo(
                        new BigDecimal("5500000")
                )
        );

        verify(transferAuthorizationPolicy)
                .assertCanCreateFrom(fromAccount);

        TransferCompletedEvent expectedEvent =
                new TransferCompletedEvent(
                        100L,
                        1L,
                        2L,
                        request.amount(),
                        Currency.VND
                );

        // Verify important execution order
        var order = inOrder(
                ledgerService,
                entityManager,
                outboxService,
                transferMapper
        );

        order.verify(ledgerService)
                .createBalancedEntries(transfer);

        order.verify(entityManager)
                .flush();

        order.verify(entityManager)
                .refresh(transfer);

        order.verify(outboxService)
                .enqueue(
                        100L,
                        "TRANSFER",
                        "TransferCompleted",
                        expectedEvent
                );

        order.verify(transferMapper)
                .toResponse(transfer);

        verifyNoMoreInteractions(outboxService);

        assertSame(expectedResponse, result);
    }

    @Test
    void createTransfer_shouldThrowInvalidTransferException_whenSourceAndDestinationAreSame() {

        // Arrange
        CreateTransferRequest request =
                new CreateTransferRequest(
                        1L,
                        1L,
                        new BigDecimal("500000"),
                        Currency.VND
                );

        // Act
        InvalidTransferException exception =
                assertThrows(
                        InvalidTransferException.class,
                        () -> transferService.createTransfer(request)
                );

        // Assert
        assertEquals(
                "Source and destination accounts must be different",
                exception.getMessage()
        );

        verifyNoInteractions(
                accountRepository,
                transferRepository,
                entityManager,
                transferMapper,
                transferAuthorizationPolicy,
                ledgerService,
                outboxService
        );
    }

    @Test
    void createTransfer_shouldThrowAccountNotFoundException_whenSourceAccountDoesNotExist() {

        // Arrange
        CreateTransferRequest request =
                new CreateTransferRequest(
                        999L,
                        2L,
                        new BigDecimal("500000"),
                        Currency.VND
                );

        AccountEntity destinationAccount =
                mock(AccountEntity.class);

        when(accountRepository.findByIdForUpdate(2L))
                .thenReturn(Optional.of(destinationAccount));

        when(accountRepository.findByIdForUpdate(999L))
                .thenReturn(Optional.empty());

        // Act
        AccountNotFoundException exception =
                assertThrows(
                        AccountNotFoundException.class,
                        () -> transferService.createTransfer(request)
                );

        // Assert
        assertEquals(
                "Account 999 was not found",
                exception.getMessage()
        );

        var order = inOrder(accountRepository);

        order.verify(accountRepository)
                .findByIdForUpdate(2L);

        order.verify(accountRepository)
                .findByIdForUpdate(999L);

        verify(transferRepository, never())
                .saveAndFlush(any(TransferEntity.class));

        verifyNoInteractions(
                transferAuthorizationPolicy,
                entityManager,
                transferMapper,
                ledgerService,
                outboxService
        );
    }

    @Test
    void createTransfer_shouldThrowAccountNotFoundException_whenDestinationAccountDoesNotExist() {

        // Arrange
        AccountEntity fromAccount = createAccount(
                1L,
                10L,
                "FROM-001",
                "5000000"
        );

        CreateTransferRequest request =
                new CreateTransferRequest(
                        1L,
                        999L,
                        new BigDecimal("500000"),
                        Currency.VND
                );

        when(accountRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(fromAccount));

        when(accountRepository.findByIdForUpdate(999L))
                .thenReturn(Optional.empty());

        // Act
        AccountNotFoundException exception =
                assertThrows(
                        AccountNotFoundException.class,
                        () -> transferService.createTransfer(request)
                );

        // Assert
        assertEquals(
                "Account 999 was not found",
                exception.getMessage()
        );

        verify(accountRepository)
                .findByIdForUpdate(1L);

        verify(accountRepository)
                .findByIdForUpdate(999L);

        verify(transferRepository, never())
                .saveAndFlush(any(TransferEntity.class));

        verifyNoInteractions(
                transferAuthorizationPolicy,
                entityManager,
                transferMapper,
                ledgerService,
                outboxService
        );
    }

    @Test
    void createTransfer_shouldThrowForbiddenOperationException_whenAuthorizationPolicyRejectsSourceAccount() {

        // Arrange
        AccountEntity fromAccount = createAccount(
                30L,
                10L,
                "FROM-001",
                "5000000"
        );

        AccountEntity destinationAccount =
                mock(AccountEntity.class);

        CreateTransferRequest request =
                new CreateTransferRequest(
                        30L,
                        50L,
                        new BigDecimal("100000"),
                        Currency.VND
                );

        when(accountRepository.findByIdForUpdate(30L))
                .thenReturn(Optional.of(fromAccount));

        when(accountRepository.findByIdForUpdate(50L))
                .thenReturn(Optional.of(destinationAccount));

        doThrow(new ForbiddenOperationException())
                .when(transferAuthorizationPolicy)
                .assertCanCreateFrom(fromAccount);

        // Act
        assertThrows(
                ForbiddenOperationException.class,
                () -> transferService.createTransfer(request)
        );

        // Assert
        assertEquals(
                0,
                fromAccount.getBalance().compareTo(
                        new BigDecimal("5000000")
                )
        );

        verify(transferAuthorizationPolicy)
                .assertCanCreateFrom(fromAccount);

        verify(accountRepository)
                .findByIdForUpdate(50L);

        verify(transferRepository, never())
                .saveAndFlush(any(TransferEntity.class));

        verifyNoInteractions(
                ledgerService,
                entityManager,
                transferMapper,
                outboxService
        );
    }

    @Test
    void createTransfer_shouldLockAccountsInIdOrderBeforeRejectingUnauthorizedSource() {

        // Arrange
        AccountEntity fromAccount = createAccount(
                20L,
                40L,
                "FROM-001",
                "5000000"
        );

        AccountEntity destinationAccount =
                mock(AccountEntity.class);

        CreateTransferRequest request =
                new CreateTransferRequest(
                        20L,
                        10L,
                        new BigDecimal("500000"),
                        Currency.VND
                );

        when(accountRepository.findByIdForUpdate(10L))
                .thenReturn(Optional.of(destinationAccount));

        when(accountRepository.findByIdForUpdate(20L))
                .thenReturn(Optional.of(fromAccount));

        doThrow(new ForbiddenOperationException())
                .when(transferAuthorizationPolicy)
                .assertCanCreateFrom(fromAccount);

        // Act
        assertThrows(
                ForbiddenOperationException.class,
                () -> transferService.createTransfer(request)
        );

        // Assert
        var order = inOrder(
                accountRepository,
                transferAuthorizationPolicy
        );

        order.verify(accountRepository)
                .findByIdForUpdate(10L);

        order.verify(accountRepository)
                .findByIdForUpdate(20L);

        order.verify(transferAuthorizationPolicy)
                .assertCanCreateFrom(fromAccount);

        verify(transferRepository, never())
                .saveAndFlush(any(TransferEntity.class));

        verifyNoInteractions(
                ledgerService,
                outboxService
        );
    }

    // =====================================================
    // OUTBOX FAILURE SCENARIOS — DAY 38
    // =====================================================

    @Test
    void createTransfer_shouldNotEnqueueEvent_whenLedgerCreationFails() {

        // Arrange
        AccountEntity fromAccount = createAccount(
                1L,
                10L,
                "FROM-001",
                "5000000"
        );

        AccountEntity toAccount = createAccount(
                2L,
                20L,
                "TO-001",
                "5000000"
        );

        CreateTransferRequest request =
                new CreateTransferRequest(
                        1L,
                        2L,
                        new BigDecimal("500000"),
                        Currency.VND
                );

        stubTransferCreation(fromAccount, toAccount);

        RuntimeException expectedException =
                new RuntimeException("Ledger creation failed");

        doThrow(expectedException)
                .when(ledgerService)
                .createBalancedEntries(any(TransferEntity.class));

        // Act
        RuntimeException actualException =
                assertThrows(
                        RuntimeException.class,
                        () -> transferService.createTransfer(request)
                );

        // Assert
        assertSame(expectedException, actualException);

        verify(transferRepository)
                .saveAndFlush(any(TransferEntity.class));

        verify(ledgerService)
                .createBalancedEntries(any(TransferEntity.class));

        verifyNoInteractions(
                entityManager,
                outboxService,
                transferMapper
        );
    }

    @Test
    void createTransfer_shouldPropagateException_whenOutboxEnqueueFails() {

        // Arrange
        AccountEntity fromAccount = createAccount(
                1L,
                10L,
                "FROM-001",
                "5000000"
        );

        AccountEntity toAccount = createAccount(
                2L,
                20L,
                "TO-001",
                "5000000"
        );

        CreateTransferRequest request =
                new CreateTransferRequest(
                        1L,
                        2L,
                        new BigDecimal("500000"),
                        Currency.VND
                );

        stubTransferCreation(fromAccount, toAccount);

        TransferCompletedEvent expectedEvent =
                new TransferCompletedEvent(
                        100L,
                        1L,
                        2L,
                        request.amount(),
                        Currency.VND
                );

        RuntimeException expectedException =
                new RuntimeException("Outbox enqueue failed");

        doThrow(expectedException)
                .when(outboxService)
                .enqueue(
                        100L,
                        "TRANSFER",
                        "TransferCompleted",
                        expectedEvent
                );

        // Act
        RuntimeException actualException =
                assertThrows(
                        RuntimeException.class,
                        () -> transferService.createTransfer(request)
                );

        // Assert
        assertSame(expectedException, actualException);

        verify(ledgerService)
                .createBalancedEntries(any(TransferEntity.class));

        verify(outboxService)
                .enqueue(
                        100L,
                        "TRANSFER",
                        "TransferCompleted",
                        expectedEvent
                );

        verifyNoInteractions(transferMapper);
    }

    // =====================================================
    // FIND TRANSFER BY ID
    // =====================================================

    @Test
    void findTransferById_shouldThrowTransferNotFoundException_whenTransferDoesNotExist() {

        // Arrange
        Long transferId = 999L;

        when(transferRepository.findById(transferId))
                .thenReturn(Optional.empty());

        // Act
        TransferNotFoundException exception =
                assertThrows(
                        TransferNotFoundException.class,
                        () -> transferService.findTransferById(transferId)
                );

        // Assert
        assertEquals(
                "Transfer 999 was not found",
                exception.getMessage()
        );

        verify(transferRepository)
                .findById(transferId);

        verifyNoInteractions(
                transferAuthorizationPolicy,
                transferMapper,
                accountRepository,
                entityManager,
                outboxService
        );
    }

    @Test
    void findTransferById_shouldReturnTransfer_whenAuthorizationPolicyAllowsRecipientTransfer() {

        // Arrange
        TransferEntity transfer = createCompletedTransfer();

        TransferResponse expectedResponse =
                mock(TransferResponse.class);

        when(transferRepository.findById(100L))
                .thenReturn(Optional.of(transfer));

        when(transferMapper.toResponse(transfer))
                .thenReturn(expectedResponse);

        // Act
        TransferResponse result =
                transferService.findTransferById(100L);

        // Assert
        assertSame(expectedResponse, result);

        verify(transferAuthorizationPolicy)
                .assertCanRead(transfer);

        verify(transferMapper)
                .toResponse(transfer);

        verifyNoInteractions(outboxService);
    }

    @Test
    void findTransferById_shouldReturnTransfer_whenAuthorizationPolicyAllowsSenderTransfer() {

        // Arrange
        TransferEntity transfer = createCompletedTransfer();

        TransferResponse expectedResponse =
                mock(TransferResponse.class);

        when(transferRepository.findById(100L))
                .thenReturn(Optional.of(transfer));

        when(transferMapper.toResponse(transfer))
                .thenReturn(expectedResponse);

        // Act
        TransferResponse result =
                transferService.findTransferById(100L);

        // Assert
        assertSame(expectedResponse, result);

        verify(transferAuthorizationPolicy)
                .assertCanRead(transfer);

        verify(transferMapper)
                .toResponse(transfer);

        verifyNoInteractions(outboxService);
    }

    @Test
    void findTransferById_shouldThrowForbiddenOperationException_whenAuthorizationPolicyRejectsTransfer() {

        // Arrange
        TransferEntity transfer = createCompletedTransfer();

        when(transferRepository.findById(100L))
                .thenReturn(Optional.of(transfer));

        doThrow(new ForbiddenOperationException())
                .when(transferAuthorizationPolicy)
                .assertCanRead(transfer);

        // Act
        assertThrows(
                ForbiddenOperationException.class,
                () -> transferService.findTransferById(100L)
        );

        // Assert
        verify(transferAuthorizationPolicy)
                .assertCanRead(transfer);

        verify(transferMapper, never())
                .toResponse(any(TransferEntity.class));

        verifyNoInteractions(outboxService);
    }

    @Test
    void findTransferById_shouldReturnTransfer_whenAuthorizationPolicyAllowsAdminTransfer() {

        // Arrange
        TransferEntity transfer = createCompletedTransfer();

        TransferResponse expectedResponse =
                mock(TransferResponse.class);

        when(transferRepository.findById(100L))
                .thenReturn(Optional.of(transfer));

        when(transferMapper.toResponse(transfer))
                .thenReturn(expectedResponse);

        // Act
        TransferResponse result =
                transferService.findTransferById(100L);

        // Assert
        assertSame(expectedResponse, result);

        verify(transferAuthorizationPolicy)
                .assertCanRead(transfer);

        verify(transferMapper)
                .toResponse(transfer);

        verifyNoInteractions(outboxService);
    }

    // =====================================================
    // TRANSFER HISTORY
    // =====================================================

    @Test
    void getTransferHistory_shouldUseCurrentUserScope_whenCurrentUserCannotViewAllHistory() {

        // Arrange
        Page<TransferEntity> emptyPage =
                new PageImpl<>(List.of());

        when(transferAuthorizationPolicy.canViewAllHistory())
                .thenReturn(false);

        when(currentUserService.getCurrentUserId())
                .thenReturn(10L);

        when(transferRepository.findAll(
                any(Specification.class),
                any(Pageable.class)
        )).thenReturn(emptyPage);

        // Act
        transferService.getTransferHistory(
                0,
                20,
                null,
                null,
                null,
                null
        );

        // Assert
        verify(transferAuthorizationPolicy)
                .canViewAllHistory();

        verify(currentUserService)
                .getCurrentUserId();

        verify(transferRepository)
                .findAll(
                        any(Specification.class),
                        any(Pageable.class)
                );

        verifyNoInteractions(outboxService);
    }

    @Test
    void getTransferHistory_shouldNotReadCurrentUserId_whenCurrentUserCanViewAllHistory() {

        // Arrange
        Page<TransferEntity> emptyPage =
                new PageImpl<>(List.of());

        when(transferAuthorizationPolicy.canViewAllHistory())
                .thenReturn(true);

        when(transferRepository.findAll(
                any(Specification.class),
                any(Pageable.class)
        )).thenReturn(emptyPage);

        // Act
        transferService.getTransferHistory(
                0,
                20,
                null,
                null,
                null,
                null
        );

        // Assert
        verify(transferAuthorizationPolicy)
                .canViewAllHistory();

        verify(currentUserService, never())
                .getCurrentUserId();

        verify(transferRepository)
                .findAll(
                        any(Specification.class),
                        any(Pageable.class)
                );

        verifyNoInteractions(outboxService);
    }

    // =====================================================
    // TEST HELPERS
    // =====================================================

    private AccountEntity createAccount(
            Long accountId,
            Long userId,
            String accountNumber,
            String balance
    ) {
        UserEntity user = new UserEntity(
                "User " + userId,
                "user" + userId + "@example.com"
        );

        ReflectionTestUtils.setField(
                user,
                "id",
                userId
        );

        AccountEntity account = new AccountEntity(
                user,
                accountNumber,
                new BigDecimal(balance),
                AccountStatus.ACTIVE
        );

        ReflectionTestUtils.setField(
                account,
                "id",
                accountId
        );

        return account;
    }

    private TransferEntity createCompletedTransfer() {

        AccountEntity fromAccount = createAccount(
                1L,
                10L,
                "FROM-001",
                "5000000"
        );

        AccountEntity toAccount = createAccount(
                2L,
                20L,
                "TO-001",
                "3000000"
        );

        TransferEntity transfer = new TransferEntity(
                fromAccount,
                toAccount,
                new BigDecimal("500000"),
                Currency.VND,
                TransferStatus.COMPLETED
        );

        ReflectionTestUtils.setField(
                transfer,
                "id",
                100L
        );

        return transfer;
    }

    private void stubTransferCreation(
            AccountEntity fromAccount,
            AccountEntity toAccount
    ) {
        when(accountRepository.findByIdForUpdate(
                fromAccount.getId()
        )).thenReturn(Optional.of(fromAccount));

        when(accountRepository.findByIdForUpdate(
                toAccount.getId()
        )).thenReturn(Optional.of(toAccount));

        when(transferRepository.saveAndFlush(
                any(TransferEntity.class)
        )).thenAnswer(invocation -> {

            TransferEntity transfer =
                    invocation.getArgument(0);

            ReflectionTestUtils.setField(
                    transfer,
                    "id",
                    100L
            );

            return transfer;
        });
    }
}