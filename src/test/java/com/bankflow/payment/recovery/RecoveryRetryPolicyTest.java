
package com.bankflow.payment.recovery;

import com.bankflow.payment.domain.RecoveryOutcome;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class RecoveryRetryPolicyTest {

    private static final Instant NOW =
            Instant.parse("2026-12-02T10:00:00Z");

    private RecoveryRetryPolicy newPolicy() {
        return new RecoveryRetryPolicy(
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(30),
                Duration.ofSeconds(60)
        );
    }

    @Test
    void unresolved_shouldScheduleAfter30Seconds() {
        Instant actual = newPolicy()
                .nextRetryAt(RecoveryOutcome.UNRESOLVED);

        assertEquals(NOW.plusSeconds(30), actual);
    }

    @Test
    void deferred_shouldScheduleAfter60Seconds() {
        Instant actual = newPolicy()
                .nextRetryAt(RecoveryOutcome.DEFERRED);

        assertEquals(NOW.plusSeconds(60), actual);
    }

    @Test
    void resolved_shouldRejectScheduling() {
        assertThrows(
                IllegalArgumentException.class,
                () -> newPolicy().nextRetryAt(
                        RecoveryOutcome.RESOLVED
                )
        );
    }

    @Test
    void skipped_shouldRejectScheduling() {
        assertThrows(
                IllegalArgumentException.class,
                () -> newPolicy().nextRetryAt(
                        RecoveryOutcome.SKIPPED
                )
        );
    }

    @Test
    void zeroDelay_shouldBeRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new RecoveryRetryPolicy(
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        Duration.ZERO,
                        Duration.ofSeconds(60)
                )
        );
    }

    @Test
    void negativeDelay_shouldBeRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new RecoveryRetryPolicy(
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(-1)
                )
        );
    }
}
