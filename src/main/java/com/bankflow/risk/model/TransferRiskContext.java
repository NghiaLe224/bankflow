package com.bankflow.risk.model;

import java.math.BigDecimal;

public record TransferRiskContext (
        BigDecimal amount,
        String currency,
        BigDecimal balanceBeforeTransfer
) {
    public TransferRiskContext {
        if(amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Invalid amount");
        }

        if(currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("Currency must not be blank");
        }

        if(balanceBeforeTransfer == null || balanceBeforeTransfer.signum() <= 0) {
            throw new IllegalArgumentException("Invalid balance before transfer");
        }

        if (amount.compareTo(balanceBeforeTransfer) > 0) {
            throw new IllegalArgumentException(
                    "Transfer amount must not exceed balance before transfer"
            );
        }
    }
}
