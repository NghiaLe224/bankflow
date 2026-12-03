
package com.bankflow.payment.service;

import com.bankflow.common.exception.CircuitBreakerOpenException;
import com.bankflow.common.exception.PaymentNotFoundException;
import com.bankflow.common.exception.TransientProviderException;
import com.bankflow.payment.domain.PaymentStatus;
import com.bankflow.payment.domain.RecoveryOutcome;
import com.bankflow.payment.entity.PaymentEntity;
import com.bankflow.payment.provider.ProviderPaymentResult;
import com.bankflow.payment.provider.ProviderPaymentStatus;
import com.bankflow.payment.repository.PaymentRepository;
import com.bankflow.payment.resilience.ResilientPaymentStatusClient;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
public class PaymentReconciliationService {

    private final PaymentRepository paymentRepository;
    private final PaymentResultService paymentResultService;
    private final ResilientPaymentStatusClient statusClient;

    public PaymentReconciliationService(
            PaymentRepository paymentRepository,
            PaymentResultService paymentResultService,
            ResilientPaymentStatusClient statusClient
    ) {
        this.paymentRepository =
                Objects.requireNonNull(paymentRepository);

        this.paymentResultService =
                Objects.requireNonNull(paymentResultService);

        this.statusClient =
                Objects.requireNonNull(statusClient);
    }

    public RecoveryOutcome reconcile(Long paymentId) {

        PaymentEntity payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException(
                        "Payment with id: " + paymentId + " not found"
                ));

        if (payment.getStatus() != PaymentStatus.UNKNOWN) {
            return RecoveryOutcome.SKIPPED;
        }

        ProviderPaymentResult result;

        try {
            result = statusClient.getStatus(
                    payment.getMerchantReference()
            );
        } catch (CircuitBreakerOpenException | TransientProviderException e) {
            return RecoveryOutcome.DEFERRED;
        }

        if (result == null || result.status() == null) {
            throw new IllegalStateException(
                    "Provider returned an invalid status response"
            );
        }

        if (result.status() == ProviderPaymentStatus.SUCCESS
                || result.status() == ProviderPaymentStatus.FAILED) {

            paymentResultService.applyResult(paymentId, result);
            return RecoveryOutcome.RESOLVED;
        }

        return RecoveryOutcome.UNRESOLVED;
    }
}
