package com.bankflow.reconciliation.model;

import com.bankflow.transfer.enums.TransferStatus;

import java.math.BigDecimal;
import java.util.Objects;

public record LedgerSnapshot(
        Long transferId,
        TransferStatus status,
        BigDecimal transferAmount,
        long entryCount,
        long debitCount,
        long creditCount,
        BigDecimal debitTotal,
        BigDecimal creditTotal,
        long amountMismatchCount,
        long currencyMismatchCount,
        long accountMismatchCount
) {

    public LedgerSnapshot {
        if (transferId == null || transferId <= 0) {
            throw new IllegalArgumentException(
                    "Transfer ID must be positive"
            );
        }

        Objects.requireNonNull(
                status,
                "Transfer status must not be null"
        );

        Objects.requireNonNull(
                transferAmount,
                "Transfer amount must not be null"
        );

        Objects.requireNonNull(
                debitTotal,
                "Debit total must not be null"
        );

        Objects.requireNonNull(
                creditTotal,
                "Credit total must not be null"
        );

        if (entryCount < 0
                || debitCount < 0
                || creditCount < 0
                || amountMismatchCount < 0
                || currencyMismatchCount < 0
                || accountMismatchCount < 0) {

            throw new IllegalArgumentException(
                    "Ledger counts must not be negative"
            );
        }
    }
}