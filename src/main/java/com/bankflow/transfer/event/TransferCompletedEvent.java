package com.bankflow.transfer.event;

import com.bankflow.transfer.enums.Currency;

import java.math.BigDecimal;

public record TransferCompletedEvent(
        Long transferId,
        Long fromAccountId,
        Long toAccountId,
        BigDecimal amount,
        Currency currency
) {
}
