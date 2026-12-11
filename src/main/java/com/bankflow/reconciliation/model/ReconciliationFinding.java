package com.bankflow.reconciliation.model;

import java.util.Objects;

public record ReconciliationFinding(
        DiscrepancyType discrepancyType,
        Long aggregateId,
        String description
) {

    public ReconciliationFinding {
        Objects.requireNonNull(
                discrepancyType,
                "Discrepancy type must not be null"
        );
        if (aggregateId == null || aggregateId <= 0) {
            throw new IllegalArgumentException(
                    "Aggregate ID must be positive"
            );
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException(
                    "Description must not be blank"
            );
        }
    }

    public ReconciliationType reconciliationType() {
        return discrepancyType.getReconciliationType();
    }

    public boolean isMismatch() {
        return discrepancyType.isMismatch();
    }

    public boolean isUnresolved() {
        return discrepancyType.isUnresolved();
    }
}