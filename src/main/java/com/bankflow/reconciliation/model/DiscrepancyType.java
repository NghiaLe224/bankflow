package com.bankflow.reconciliation.model;

public enum DiscrepancyType {

    // Payment discrepancies

    PAYMENT_STATUS_MISMATCH(
            ReconciliationType.PAYMENT, true
    ),

    PROVIDER_REFERENCE_MISMATCH(
            ReconciliationType.PAYMENT, true
    ),

    MISSING_PROVIDER_REFERENCE(
            ReconciliationType.PAYMENT, true
    ),

    MISSING_MERCHANT_REFERENCE(
            ReconciliationType.PAYMENT, true
    ),

    PROVIDER_RECORD_NOT_FOUND(
            ReconciliationType.PAYMENT, false
    ),

    PROVIDER_LOOKUP_FAILED(
            ReconciliationType.PAYMENT, false
    ),

    INVALID_PROVIDER_RESPONSE(
            ReconciliationType.PAYMENT, false
    ),

    PROVIDER_STATUS_PENDING(
            ReconciliationType.PAYMENT, false
    ),

    // Ledger discrepancies

    MISSING_LEDGER_ENTRY(
            ReconciliationType.LEDGER, true
    ),

    UNEXPECTED_LEDGER_ENTRY(
            ReconciliationType.LEDGER, true
    ),

    LEDGER_AMOUNT_MISMATCH(
            ReconciliationType.LEDGER, true
    ),

    LEDGER_CURRENCY_MISMATCH(
            ReconciliationType.LEDGER, true
    ),

    LEDGER_ACCOUNT_MISMATCH(
            ReconciliationType.LEDGER, true
    ),

    UNEXPECTED_LEDGER_FOR_NON_COMPLETED_TRANSFER(
            ReconciliationType.LEDGER, true
    );

    private final ReconciliationType reconciliationType;
    private final boolean mismatch;

    DiscrepancyType(
            ReconciliationType reconciliationType,
            boolean mismatch
    ) {
        this.reconciliationType = reconciliationType;
        this.mismatch = mismatch;
    }

    public ReconciliationType getReconciliationType() {
        return reconciliationType;
    }

    public boolean isMismatch() {
        return mismatch;
    }

    public boolean isUnresolved() {
        return !mismatch;
    }
}