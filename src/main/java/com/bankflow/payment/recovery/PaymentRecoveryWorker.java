
package com.bankflow.payment.recovery;

import com.bankflow.common.exception.CircuitBreakerOpenException;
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

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

@Service
public class PaymentRecoveryWorker {

    private final PaymentRecoveryClaimService claimService;
    private final PaymentRecoveryClaimRepository claimRepository;
    private final PaymentRecoveryTerminalService terminalService;
    private final PaymentRepository paymentRepository;
    private final ResilientPaymentStatusClient statusClient;
    private final RecoveryRetryPolicy retryPolicy;

    public PaymentRecoveryWorker(
            PaymentRecoveryClaimService claimService,
            PaymentRecoveryClaimRepository claimRepository,
            PaymentRecoveryTerminalService terminalService,
            PaymentRepository paymentRepository,
            ResilientPaymentStatusClient statusClient,
            RecoveryRetryPolicy retryPolicy
    ) {
        this.claimService = Objects.requireNonNull(claimService);
        this.claimRepository = Objects.requireNonNull(claimRepository);
        this.terminalService = Objects.requireNonNull(terminalService);
        this.paymentRepository = Objects.requireNonNull(paymentRepository);
        this.statusClient = Objects.requireNonNull(statusClient);
        this.retryPolicy = Objects.requireNonNull(retryPolicy);
    }

    public RecoveryOutcome process(Long paymentId) {
        Objects.requireNonNull(paymentId, "paymentId");

        // Step 1: Claim ownership
        Optional<RecoveryClaim> optionalClaim =
                claimService.claim(paymentId);

        if (optionalClaim.isEmpty()) {
            return RecoveryOutcome.SKIPPED;
        }

        RecoveryClaim claim = optionalClaim.get();

        // Step 2: Read payment after acquiring ownership.
        PaymentEntity payment = paymentRepository
                .findById(paymentId)
                .orElseThrow();

        ProviderPaymentResult result;

        // Step 3: External call, outside a long DB transaction.
        try {
            result = statusClient.getStatus(
                    payment.getMerchantReference()
            );
        } catch (CircuitBreakerOpenException
                 | TransientProviderException e) {

            Instant nextRetryAt = retryPolicy.nextRetryAt(
                    RecoveryOutcome.DEFERRED
            );

            boolean completed = claimRepository.completeDeferred(
                    claim,
                    nextRetryAt
            );

            return completed
                    ? RecoveryOutcome.DEFERRED
                    : RecoveryOutcome.SKIPPED;
        }

        // Step 4: Validate provider response.
        if (result == null || result.status() == null) {
            throw new IllegalStateException(
                    "Provider returned an invalid status response"
            );
        }

        // Step 5: Terminal result.
        if (result.status() == ProviderPaymentStatus.SUCCESS
                || result.status() == ProviderPaymentStatus.FAILED) {

            boolean completed = terminalService.completeTerminal(
                    claim,
                    result
            );

            return completed
                    ? RecoveryOutcome.RESOLVED
                    : RecoveryOutcome.SKIPPED;
        }

        // Step 6: Non-terminal result.
        Instant nextRetryAt = retryPolicy.nextRetryAt(
                RecoveryOutcome.UNRESOLVED
        );

        boolean completed = claimRepository.completeUnresolved(
                claim,
                nextRetryAt
        );

        return completed
                ? RecoveryOutcome.UNRESOLVED
                : RecoveryOutcome.SKIPPED;
    }
}
