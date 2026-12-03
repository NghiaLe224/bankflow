
package com.bankflow.payment.service;

import com.bankflow.common.exception.PaymentNotFoundException;
import com.bankflow.payment.entity.PaymentEntity;
import com.bankflow.payment.repository.PaymentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;

@Service
public class PaymentRecoveryMetadataService {

    private final PaymentRepository paymentRepository;

    public PaymentRecoveryMetadataService(
            PaymentRepository paymentRepository
    ) {
        this.paymentRepository =
                Objects.requireNonNull(paymentRepository);
    }

    @Transactional
    public void recordUnresolved(
            Long paymentId,
            Instant nextRetryAt
    ) {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(nextRetryAt, "nextRetryAt");

        PaymentEntity payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException(
                        "Payment with id: " + paymentId + " not found"
                ));

        payment.recordUnresolvedRecovery(nextRetryAt);
    }

    @Transactional
    public void scheduleDeferred(
            Long paymentId,
            Instant nextRetryAt
    ) {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(nextRetryAt, "nextRetryAt");

        PaymentEntity payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException(
                        "Payment with id: " + paymentId + " not found"
                ));

        payment.scheduleNextRecovery(nextRetryAt);
    }
}
