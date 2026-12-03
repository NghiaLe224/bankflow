
package com.bankflow.payment.recovery;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record RecoveryClaim(
        Long paymentId,
        UUID token,
        Instant leaseUntil
) {
    public RecoveryClaim {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(leaseUntil, "leaseUntil");
    }
}
