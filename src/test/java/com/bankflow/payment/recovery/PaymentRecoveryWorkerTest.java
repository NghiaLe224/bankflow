
package com.bankflow.payment.recovery;

import com.bankflow.common.exception.TransientProviderException;
import com.bankflow.payment.domain.RecoveryOutcome;
import com.bankflow.payment.entity.PaymentEntity;
import com.bankflow.payment.provider.ProviderPaymentResult;
import com.bankflow.payment.provider.ProviderPaymentStatus;
import com.bankflow.payment.repository.PaymentRecoveryClaimRepository;
import com.bankflow.payment.repository.PaymentRepository;
import com.bankflow.payment.resilience.ResilientPaymentStatusClient;
import com.bankflow.payment.service.PaymentRecoveryClaimService;
import com.bankflow.payment.service.PaymentRecoveryTerminalService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentRecoveryWorkerTest {

    private static final Long PAYMENT_ID = 101L;
    private static final String MERCHANT_REF = "PAY-101";
    private static final Instant NOW =
            Instant.parse("2026-12-03T10:00:00Z");

    @Mock
    private PaymentRecoveryClaimService claimService;

    @Mock
    private PaymentRecoveryClaimRepository claimRepository;

    @Mock
    private PaymentRecoveryTerminalService terminalService;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private ResilientPaymentStatusClient statusClient;

    @Mock
    private PaymentEntity payment;

    private RecoveryClaim claim;
    private PaymentRecoveryWorker worker;

    @BeforeEach
    void setUp() {
        claim = new RecoveryClaim(
                PAYMENT_ID,
                UUID.randomUUID(),
                NOW.plusSeconds(300)
        );

        RecoveryRetryPolicy retryPolicy = new RecoveryRetryPolicy(
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(30),
                Duration.ofSeconds(60)
        );

        worker = new PaymentRecoveryWorker(
                claimService,
                claimRepository,
                terminalService,
                paymentRepository,
                statusClient,
                retryPolicy
        );
    }

    private void givenClaimedPayment() {
        when(claimService.claim(PAYMENT_ID))
                .thenReturn(Optional.of(claim));

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        when(payment.getMerchantReference())
                .thenReturn(MERCHANT_REF);
    }

    @Test
    void claimUnavailable_shouldSkipWithoutCallingProvider() {
        when(claimService.claim(PAYMENT_ID))
                .thenReturn(Optional.empty());

        RecoveryOutcome outcome = worker.process(PAYMENT_ID);

        assertEquals(RecoveryOutcome.SKIPPED, outcome);

        verifyNoInteractions(
                statusClient,
                terminalService,
                claimRepository,
                paymentRepository
        );
    }

    @Test
    void providerSuccess_shouldCompleteTerminal() {
        givenClaimedPayment();

        ProviderPaymentResult result = new ProviderPaymentResult(
                "PROVIDER-101",
                ProviderPaymentStatus.SUCCESS
        );

        when(statusClient.getStatus(MERCHANT_REF))
                .thenReturn(result);

        when(terminalService.completeTerminal(claim, result))
                .thenReturn(true);

        RecoveryOutcome outcome = worker.process(PAYMENT_ID);

        assertEquals(RecoveryOutcome.RESOLVED, outcome);

        verify(terminalService).completeTerminal(claim, result);
        verifyNoInteractions(claimRepository);
    }

    @Test
    void providerPending_shouldCompleteUnresolved() {
        givenClaimedPayment();

        ProviderPaymentResult result = new ProviderPaymentResult(
                "PROVIDER-101",
                ProviderPaymentStatus.PENDING
        );

        when(statusClient.getStatus(MERCHANT_REF))
                .thenReturn(result);

        when(claimRepository.completeUnresolved(
                claim, NOW.plusSeconds(30)
        )).thenReturn(true);

        RecoveryOutcome outcome = worker.process(PAYMENT_ID);

        assertEquals(RecoveryOutcome.UNRESOLVED, outcome);

        verify(claimRepository).completeUnresolved(
                claim, NOW.plusSeconds(30)
        );

        verifyNoInteractions(terminalService);
    }

    @Test
    void transientFailure_shouldCompleteDeferred() {
        givenClaimedPayment();

        when(statusClient.getStatus(MERCHANT_REF))
                .thenThrow(
                        new TransientProviderException(
                                "Provider temporarily unavailable"
                        )
                );

        when(claimRepository.completeDeferred(
                claim, NOW.plusSeconds(60)
        )).thenReturn(true);

        RecoveryOutcome outcome = worker.process(PAYMENT_ID);

        assertEquals(RecoveryOutcome.DEFERRED, outcome);

        verify(claimRepository).completeDeferred(
                claim, NOW.plusSeconds(60)
        );

        verifyNoInteractions(terminalService);
    }
}
