package com.bankflow.reconciliation.model;

import com.bankflow.payment.domain.PaymentStatus;

import java.time.OffsetDateTime;
import java.util.Objects;

public record PaymentSnapshot(
        Long paymentId,
        String merchantReference,
        String providerReference,
        PaymentStatus status,
        OffsetDateTime updatedAt
) {

    public PaymentSnapshot {

        if (paymentId == null || paymentId <= 0) {
            throw new IllegalArgumentException(
                    "Payment ID must be positive"
            );
        }

        Objects.requireNonNull(
                status,
                "Payment status must not be null"
        );

        Objects.requireNonNull(
                updatedAt,
                "Updated time must not be null"
        );
    }
}