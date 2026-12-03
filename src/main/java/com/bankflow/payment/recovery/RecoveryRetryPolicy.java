
package com.bankflow.payment.recovery;

import com.bankflow.payment.domain.RecoveryOutcome;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public final class RecoveryRetryPolicy {

    private final Clock clock;
    private final Duration unresolvedDelay;
    private final Duration deferredDelay;

    public RecoveryRetryPolicy(
            Clock clock,
            Duration unresolvedDelay,
            Duration deferredDelay
    ) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.unresolvedDelay = requirePositive(
                unresolvedDelay, "unresolvedDelay"
        );
        this.deferredDelay = requirePositive(
                deferredDelay, "deferredDelay"
        );
    }

    private static Duration requirePositive(
            Duration duration,
            String name
    ) {
        Objects.requireNonNull(duration, name);

        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(
                    name + " must be positive"
            );
        }

        return duration;
    }

    public Instant nextRetryAt(RecoveryOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome");

        Duration delay = switch (outcome) {
            case UNRESOLVED -> unresolvedDelay;
            case DEFERRED -> deferredDelay;

            case RESOLVED, SKIPPED ->
                    throw new IllegalArgumentException(
                            "Outcome does not require retry: " + outcome
                    );
        };

        return clock.instant().plus(delay);
    }
}
