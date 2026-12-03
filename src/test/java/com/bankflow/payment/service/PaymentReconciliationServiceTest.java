
package com.bankflow.payment.service;

import com.bankflow.common.exception.PaymentNotFoundException;
import com.bankflow.common.exception.TransientProviderException;
import com.bankflow.payment.domain.PaymentStatus;
import com.bankflow.payment.domain.RecoveryOutcome;
import com.bankflow.payment.entity.PaymentEntity;
import com.bankflow.payment.provider.PaymentProvider;
import com.bankflow.payment.provider.ProviderPaymentResult;
import com.bankflow.payment.provider.ProviderPaymentStatus;
import com.bankflow.payment.repository.PaymentRepository;
import com.bankflow.payment.resilience.CircuitBreaker;
import com.bankflow.payment.resilience.CircuitBreakerExecutor;
import com.bankflow.payment.resilience.ResilientPaymentStatusClient;
import com.bankflow.payment.resilience.RetryExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentReconciliationServiceTest {

    private static final Long PAYMENT_ID = 101L;
    private static final String MERCHANT_REF = "PAY-101";
    private static final String PROVIDER_REF = "PROVIDER-001";

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentProvider paymentProvider;

    @Mock
    private PaymentResultService paymentResultService;

    private PaymentReconciliationService reconciliationService;
    private PaymentEntity payment;

    @BeforeEach
    void setUp() {
        payment = mock(PaymentEntity.class);

        // Threshold cao để retry tests không bị breaker chặn.
        reconciliationService = newService(10);
    }

    private PaymentReconciliationService newService(
            int failureThreshold
    ) {
        RetryExecutor retryExecutor = new RetryExecutor(
                3,
                retryNumber -> 0L,
                millis -> {}
        );

        CircuitBreaker breaker = new CircuitBreaker(
                failureThreshold,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        CircuitBreakerExecutor circuitExecutor =
                new CircuitBreakerExecutor(breaker);

        ResilientPaymentStatusClient statusClient =
                new ResilientPaymentStatusClient(
                        paymentProvider,
                        retryExecutor,
                        circuitExecutor
                );

        return new PaymentReconciliationService(
                paymentRepository,
                paymentResultService,
                statusClient
        );
    }

    private void givenPaymentWithStatus(PaymentStatus status) {
        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        when(payment.getStatus()).thenReturn(status);
    }

    private void givenUnknownPayment() {
        givenPaymentWithStatus(PaymentStatus.UNKNOWN);

        when(payment.getMerchantReference())
                .thenReturn(MERCHANT_REF);
    }

    private ProviderPaymentResult result(
            ProviderPaymentStatus status
    ) {
        return new ProviderPaymentResult(PROVIDER_REF, status);
    }

    // TEST 1 — Payment does not exist.

    @Test
    void paymentNotFound_shouldThrowException() {
        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.empty());

        assertThrows(
                PaymentNotFoundException.class,
                () -> reconciliationService.reconcile(PAYMENT_ID)
        );

        verifyNoInteractions(
                paymentProvider,
                paymentResultService
        );
    }

    // TEST 2 — SUCCESS payment should not be reconciled.

    @Test
    void successPayment_shouldSkipReconciliation() {
        givenPaymentWithStatus(PaymentStatus.SUCCESS);

        reconciliationService.reconcile(PAYMENT_ID);

        verifyNoInteractions(
                paymentProvider,
                paymentResultService
        );
    }

    // TEST 3 — FAILED payment should not be reconciled.

    @Test
    void failedPayment_shouldSkipReconciliation() {
        givenPaymentWithStatus(PaymentStatus.FAILED);

        reconciliationService.reconcile(PAYMENT_ID);

        verifyNoInteractions(
                paymentProvider,
                paymentResultService
        );
    }

    // TEST 4 — PENDING payment should not be reconciled.

    @Test
    void pendingPayment_shouldSkipReconciliation() {
        givenPaymentWithStatus(PaymentStatus.PENDING);

        reconciliationService.reconcile(PAYMENT_ID);

        verifyNoInteractions(
                paymentProvider,
                paymentResultService
        );
    }

    // TEST 5 — UNKNOWN + provider SUCCESS.

    @Test
    void unknownPayment_providerSuccess_shouldApplyResult() {
        givenUnknownPayment();

        ProviderPaymentResult success =
                result(ProviderPaymentStatus.SUCCESS);

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenReturn(success);

        reconciliationService.reconcile(PAYMENT_ID);

        verify(paymentProvider).getStatus(MERCHANT_REF);
        verify(paymentResultService)
                .applyResult(PAYMENT_ID, success);

        verify(paymentProvider, never()).charge(any());
        verifyNoMoreInteractions(
                paymentProvider,
                paymentResultService
        );
    }

    // TEST 6 — UNKNOWN + provider FAILED.

    @Test
    void unknownPayment_providerFailed_shouldApplyResult() {
        givenUnknownPayment();

        ProviderPaymentResult failed =
                result(ProviderPaymentStatus.FAILED);

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenReturn(failed);

        reconciliationService.reconcile(PAYMENT_ID);

        verify(paymentProvider).getStatus(MERCHANT_REF);
        verify(paymentResultService)
                .applyResult(PAYMENT_ID, failed);

        verify(paymentProvider, never()).charge(any());
        verifyNoMoreInteractions(
                paymentProvider,
                paymentResultService
        );
    }

    // TEST 7 — Provider still PENDING.

    @Test
    void unknownPayment_providerPending_shouldNotUpdate() {
        givenUnknownPayment();

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenReturn(result(ProviderPaymentStatus.PENDING));

        reconciliationService.reconcile(PAYMENT_ID);

        verify(paymentProvider).getStatus(MERCHANT_REF);
        verifyNoInteractions(paymentResultService);
        verify(paymentProvider, never()).charge(any());
    }

    // TEST 8 — Provider returns null.

    @Test
    void providerReturnsNull_shouldThrowWithoutUpdating() {
        givenUnknownPayment();

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenReturn(null);

        assertThrows(
                IllegalStateException.class,
                () -> reconciliationService.reconcile(PAYMENT_ID)
        );

        verify(paymentProvider).getStatus(MERCHANT_REF);
        verifyNoInteractions(paymentResultService);
        verify(paymentProvider, never()).charge(any());
    }

    // TEST 9 — Provider result has null status.

    @Test
    void providerReturnsNullStatus_shouldThrowWithoutUpdating() {
        givenUnknownPayment();

        ProviderPaymentResult invalidResult =
                mock(ProviderPaymentResult.class);

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenReturn(invalidResult);

        assertThrows(
                IllegalStateException.class,
                () -> reconciliationService.reconcile(PAYMENT_ID)
        );

        verify(paymentProvider).getStatus(MERCHANT_REF);
        verifyNoInteractions(paymentResultService);
        verify(paymentProvider, never()).charge(any());
    }

    // TEST 10 — Unexpected provider exception propagates.

    @Test
    void providerLookupFailure_shouldPropagateWithoutUpdating() {
        givenUnknownPayment();

        RuntimeException failure =
                new RuntimeException("Unexpected provider error");

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenThrow(failure);

        RuntimeException thrown = assertThrows(
                RuntimeException.class,
                () -> reconciliationService.reconcile(PAYMENT_ID)
        );

        assertSame(failure, thrown);

        verify(paymentProvider).getStatus(MERCHANT_REF);
        verifyNoInteractions(paymentResultService);
        verify(paymentProvider, never()).charge(any());
    }

    // TEST 11 — Two transient failures, then SUCCESS.

    @Test
    void transientFailureTwice_thenSuccess_shouldRetryThreeTimes() {
        givenUnknownPayment();

        ProviderPaymentResult success =
                result(ProviderPaymentStatus.SUCCESS);

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenThrow(
                        new TransientProviderException(
                                "503 - first failure"
                        )
                )
                .thenThrow(
                        new TransientProviderException(
                                "503 - second failure"
                        )
                )
                .thenReturn(success);

        reconciliationService.reconcile(PAYMENT_ID);

        verify(paymentProvider, times(3))
                .getStatus(MERCHANT_REF);

        verify(paymentResultService)
                .applyResult(PAYMENT_ID, success);

        verify(paymentProvider, never()).charge(any());
    }

    // TEST 12 — Retry exhausted, keep UNKNOWN.

    @Test
    void transientFailures_exhausted_shouldStopWithoutApplyingResult() {
        givenUnknownPayment();

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenThrow(
                        new TransientProviderException("503")
                );

        // Service handles the transient exception.
        assertDoesNotThrow(
                () -> reconciliationService.reconcile(PAYMENT_ID)
        );

        verify(paymentProvider, times(3))
                .getStatus(MERCHANT_REF);

        verifyNoInteractions(paymentResultService);
        verify(paymentProvider, never()).charge(any());
    }

    // TEST 13 — Non-retryable failure.

    @Test
    void nonRetryableFailure_shouldStopAfterFirstAttempt() {
        givenUnknownPayment();

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenThrow(
                        new IllegalArgumentException("Invalid reference")
                );

        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> reconciliationService.reconcile(PAYMENT_ID)
        );

        assertEquals("Invalid reference", thrown.getMessage());

        verify(paymentProvider, times(1))
                .getStatus(MERCHANT_REF);

        verifyNoInteractions(paymentResultService);
        verify(paymentProvider, never()).charge(any());
    }

    // TEST 14 — Transient followed by non-retryable failure.

    @Test
    void transientFailure_thenNonRetryable_shouldStopAtSecondAttempt() {
        givenUnknownPayment();

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenThrow(
                        new TransientProviderException("503")
                )
                .thenThrow(
                        new IllegalArgumentException("Invalid reference")
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> reconciliationService.reconcile(PAYMENT_ID)
        );

        verify(paymentProvider, times(2))
                .getStatus(MERCHANT_REF);

        verifyNoInteractions(paymentResultService);
        verify(paymentProvider, never()).charge(any());
    }

    // TEST 15 — Circuit Breaker opens and blocks next attempt.

    @Test
    void circuitBreakerOpen_shouldStopWithoutApplyingResult() {
        givenUnknownPayment();

        // Use threshold 1 for this scenario only.
        reconciliationService = newService(1);

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenThrow(
                        new TransientProviderException(
                                "Provider unavailable"
                        )
                );

        assertDoesNotThrow(
                () -> reconciliationService.reconcile(PAYMENT_ID)
        );

        // First call fails; next retry is blocked by breaker.
        verify(paymentProvider, times(1))
                .getStatus(MERCHANT_REF);

        verifyNoInteractions(paymentResultService);
        verify(paymentProvider, never()).charge(any());
    }


    // Outcome Test 1 — Existing terminal payment is skipped.
    @Test
    void alreadySuccessfulPayment_shouldReturnSkipped() {
        givenPaymentWithStatus(PaymentStatus.SUCCESS);

        RecoveryOutcome outcome =
                reconciliationService.reconcile(PAYMENT_ID);

        assertEquals(RecoveryOutcome.SKIPPED, outcome);
        verifyNoInteractions(paymentProvider, paymentResultService);
    }

    // Outcome Test 2 — UNKNOWN + provider SUCCESS.
    @Test
    void providerSuccess_shouldReturnResolved() {
        givenUnknownPayment();

        ProviderPaymentResult success =
                result(ProviderPaymentStatus.SUCCESS);

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenReturn(success);

        RecoveryOutcome outcome =
                reconciliationService.reconcile(PAYMENT_ID);

        assertEquals(RecoveryOutcome.RESOLVED, outcome);

        verify(paymentResultService)
                .applyResult(PAYMENT_ID, success);

        verify(paymentProvider, never()).charge(any());
    }

    // Outcome Test 3 — UNKNOWN + provider FAILED.
    @Test
    void providerFailed_shouldReturnResolved() {
        givenUnknownPayment();

        ProviderPaymentResult failed =
                result(ProviderPaymentStatus.FAILED);

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenReturn(failed);

        RecoveryOutcome outcome =
                reconciliationService.reconcile(PAYMENT_ID);

        assertEquals(RecoveryOutcome.RESOLVED, outcome);

        verify(paymentResultService)
                .applyResult(PAYMENT_ID, failed);

        verify(paymentProvider, never()).charge(any());
    }

    // Outcome Test 4 — Provider is still PENDING.
    @Test
    void providerPending_shouldReturnUnresolved() {
        givenUnknownPayment();

        ProviderPaymentResult pending =
                result(ProviderPaymentStatus.PENDING);

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenReturn(pending);

        RecoveryOutcome outcome =
                reconciliationService.reconcile(PAYMENT_ID);

        assertEquals(RecoveryOutcome.UNRESOLVED, outcome);
        verifyNoInteractions(paymentResultService);
    }

    // Outcome Test 5 — Retry exhaustion.
    @Test
    void exhaustedRetries_shouldReturnDeferred() {
        givenUnknownPayment();

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenThrow(new TransientProviderException(
                        "Provider unavailable"
                ));

        RecoveryOutcome outcome =
                reconciliationService.reconcile(PAYMENT_ID);

        assertEquals(RecoveryOutcome.DEFERRED, outcome);

        verify(paymentProvider, times(3))
                .getStatus(MERCHANT_REF);

        verifyNoInteractions(paymentResultService);
    }

    // Outcome Test 6 — Circuit breaker blocks recovery.
    @Test
    void circuitBreakerOpen_shouldReturnDeferred() {
        givenUnknownPayment();

        reconciliationService = newService(1);

        when(paymentProvider.getStatus(MERCHANT_REF))
                .thenThrow(new TransientProviderException(
                        "Provider unavailable"
                ));

        RecoveryOutcome outcome =
                reconciliationService.reconcile(PAYMENT_ID);

        assertEquals(RecoveryOutcome.DEFERRED, outcome);

        verify(paymentProvider, times(1))
                .getStatus(MERCHANT_REF);

        verifyNoInteractions(paymentResultService);
    }

    // Outcome Test 7 — PENDING payment is skipped.
    @Test
    void existingPendingPayment_shouldReturnSkipped() {
        givenPaymentWithStatus(PaymentStatus.PENDING);

        RecoveryOutcome outcome =
                reconciliationService.reconcile(PAYMENT_ID);

        assertEquals(RecoveryOutcome.SKIPPED, outcome);
        verifyNoInteractions(paymentProvider, paymentResultService);
    }

}
