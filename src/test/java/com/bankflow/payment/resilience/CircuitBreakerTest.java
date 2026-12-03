package com.bankflow.payment.resilience;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

public class CircuitBreakerTest {

    @Test
    void newCircuitBreaker_shouldStartInClosedState() {
        CircuitBreaker circuitBreaker = new CircuitBreaker(
                3,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        CircuitBreakerState state = circuitBreaker.getState();
        assertEquals(CircuitBreakerState.CLOSED, state);
    }

    @Test
    void invalidFailureThreshold_shouldThrowException() {
        assertThrows(IllegalArgumentException.class, () -> new CircuitBreaker(
                0,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        ));
    }

    @Test
    void negativeFailureThreshold_shouldThrowException() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new CircuitBreaker(
                        -1,
                        Duration.ofSeconds(10),
                        Clock.systemUTC()
                )
        );
    }

    @Test
    void zeroOpenDuration_shouldThrowException() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new CircuitBreaker(
                        3,
                        Duration.ZERO,
                        Clock.systemUTC()
                )
        );
    }

    @Test
    void negativeOpenDuration_shouldThrowException() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new CircuitBreaker(
                        3,
                        Duration.ofSeconds(-1),
                        Clock.systemUTC()
                )
        );
    }

    @Test
    void closedCircuitBreaker_shouldAllowRequests() {
        CircuitBreaker circuitBreaker = new CircuitBreaker(
                3,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        Optional<CircuitBreakerPermit> firstPermission =
                circuitBreaker.tryAcquirePermission();

        Optional<CircuitBreakerPermit> secondPermission =
                circuitBreaker.tryAcquirePermission();

        assertTrue(firstPermission.isPresent());
        assertTrue(secondPermission.isPresent());

        assertFalse(firstPermission.get().probe());
        assertFalse(secondPermission.get().probe());

        assertEquals(
                0L,
                firstPermission.get().generation()
        );

        assertEquals(
                CircuitBreakerState.CLOSED,
                circuitBreaker.getState()
        );
    }

    @Test
    void permit_shouldExposeGenerationAndProbeFlag() {
        CircuitBreaker circuitBreaker = new CircuitBreaker(
                3,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        CircuitBreakerPermit permit =
                new CircuitBreakerPermit(circuitBreaker, 2L, true);

        assertEquals(2L, permit.generation());
        assertTrue(permit.probe());
        assertTrue(permit.belongsTo(circuitBreaker));
    }

    @Test
    void oneFailure_shouldKeepCircuitClosed() {
        CircuitBreaker circuitBreaker = new CircuitBreaker(
                3,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        CircuitBreakerPermit permit =
                circuitBreaker.tryAcquirePermission().orElseThrow();

        circuitBreaker.recordFailure(permit);

        assertEquals(
                CircuitBreakerState.CLOSED,
                circuitBreaker.getState()
        );
    }

    @Test
    void reachingFailureThreshold_shouldOpenCircuit() {
        CircuitBreaker circuitBreaker = new CircuitBreaker(
                3,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        for (int i = 0; i < 3; i++) {
            CircuitBreakerPermit permit =
                    circuitBreaker.tryAcquirePermission().orElseThrow();

            circuitBreaker.recordFailure(permit);
        }

        assertEquals(
                CircuitBreakerState.OPEN,
                circuitBreaker.getState()
        );

        assertTrue(circuitBreaker.tryAcquirePermission().isEmpty());
    }

    @Test
    void recordingSamePermitTwice_shouldCountOnlyOnce() {
        CircuitBreaker circuitBreaker = new CircuitBreaker(
                2,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        CircuitBreakerPermit permit =
                circuitBreaker.tryAcquirePermission().orElseThrow();

        circuitBreaker.recordFailure(permit);
        circuitBreaker.recordFailure(permit);

        assertEquals(
                CircuitBreakerState.CLOSED,
                circuitBreaker.getState()
        );
    }

    @Test
    void openCircuit_afterCooldown_shouldAllowOneProbe() {
        MutableClock clock = new MutableClock(
                Instant.parse("2026-11-28T10:00:00Z")
        );

        CircuitBreaker breaker = new CircuitBreaker(
                2,
                Duration.ofSeconds(10),
                clock
        );

        for (int i = 0; i < 2; i++) {
            CircuitBreakerPermit permit =
                    breaker.tryAcquirePermission().orElseThrow();

            breaker.recordFailure(permit);
        }

        assertEquals(CircuitBreakerState.OPEN, breaker.getState());

        clock.advance(Duration.ofSeconds(9));

        assertTrue(breaker.tryAcquirePermission().isEmpty());

        clock.advance(Duration.ofSeconds(1));

        CircuitBreakerPermit probe =
                breaker.tryAcquirePermission().orElseThrow();

        assertEquals(CircuitBreakerState.HALF_OPEN, breaker.getState());
        assertTrue(probe.probe());

        assertTrue(breaker.tryAcquirePermission().isEmpty());
    }

    @Test
    void halfOpenProbeSuccess_shouldCloseCircuit() {
        MutableClock clock = new MutableClock(
                Instant.parse("2026-11-28T10:00:00Z")
        );

        CircuitBreaker circuitBreaker = new CircuitBreaker(
                2,
                Duration.ofSeconds(10),
                clock
        );

        for(int i = 0; i < 2; ++i) {
            CircuitBreakerPermit permit = circuitBreaker.tryAcquirePermission()
                    .orElseThrow();
            circuitBreaker.recordFailure(permit);
        }

        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());

        clock.advance(Duration.ofSeconds(11));

        CircuitBreakerPermit probe = circuitBreaker.tryAcquirePermission()
                .orElseThrow();

        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());

        circuitBreaker.recordSuccess(probe);

        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
        assertTrue(probe.probe());
        CircuitBreakerPermit nextPermit =
                circuitBreaker.tryAcquirePermission().orElseThrow();

        assertFalse(nextPermit.probe());
        assertEquals(
                CircuitBreakerState.CLOSED,
                circuitBreaker.getState()
        );
    }

    @Test
    void halfOpenProbeFailure_shouldReopenCircuit() {
        MutableClock clock = new MutableClock(
                Instant.parse("2026-11-28T10:00:00Z")
        );

        CircuitBreaker circuitBreaker = new CircuitBreaker(
                2,
                Duration.ofSeconds(10),
                clock
        );

        for(int i = 0; i < 2; ++i) {
            CircuitBreakerPermit permit = circuitBreaker.tryAcquirePermission()
                    .orElseThrow();
            circuitBreaker.recordFailure(permit);
        }

        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());

        clock.advance(Duration.ofSeconds(11));
        CircuitBreakerPermit probe = circuitBreaker.tryAcquirePermission()
                .orElseThrow();

        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());

        circuitBreaker.recordFailure(probe);

        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());
        assertTrue(circuitBreaker.tryAcquirePermission().isEmpty());
    }

    @Test
    void permitFromAnotherBreaker_shouldBeRejected() {
        CircuitBreaker breakerA = new CircuitBreaker(
                2, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreaker breakerB = new CircuitBreaker(
                2, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerPermit permitA =
                breakerA.tryAcquirePermission().orElseThrow();

        assertThrows(
                IllegalArgumentException.class,
                () -> breakerB.recordFailure(permitA)
        );

        breakerA.recordFailure(permitA);

        assertEquals(
                CircuitBreakerState.CLOSED,
                breakerA.getState()
        );
    }

    @Test
    void staleSuccess_shouldNotCloseOpenCircuit() {
        CircuitBreaker breaker = new CircuitBreaker(
                1, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerPermit slowPermit =
                breaker.tryAcquirePermission().orElseThrow();

        CircuitBreakerPermit failedPermit =
                breaker.tryAcquirePermission().orElseThrow();

        breaker.recordFailure(failedPermit);

        assertEquals(
                CircuitBreakerState.OPEN,
                breaker.getState()
        );

        breaker.recordSuccess(slowPermit);

        assertEquals(
                CircuitBreakerState.OPEN,
                breaker.getState()
        );
    }

    @Test
    void success_shouldResetConsecutiveFailures() {
        CircuitBreaker breaker = new CircuitBreaker(
                2, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerPermit first =
                breaker.tryAcquirePermission().orElseThrow();
        breaker.recordFailure(first);

        CircuitBreakerPermit second =
                breaker.tryAcquirePermission().orElseThrow();
        breaker.recordSuccess(second);

        CircuitBreakerPermit third =
                breaker.tryAcquirePermission().orElseThrow();
        breaker.recordFailure(third);

        assertEquals(
                CircuitBreakerState.CLOSED,
                breaker.getState()
        );
    }

    @Test
    void ignoredResult_shouldNotIncreaseFailureCount() {
        CircuitBreaker breaker = new CircuitBreaker(
                2, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerPermit first =
                breaker.tryAcquirePermission().orElseThrow();
        breaker.recordFailure(first);

        CircuitBreakerPermit ignored =
                breaker.tryAcquirePermission().orElseThrow();
        breaker.recordIgnored(ignored);

        assertEquals(CircuitBreakerState.CLOSED, breaker.getState());

        CircuitBreakerPermit next =
                breaker.tryAcquirePermission().orElseThrow();
        breaker.recordFailure(next);

        assertEquals(CircuitBreakerState.OPEN, breaker.getState());
    }

    @Test
    void ignoredHalfOpenProbe_shouldAllowAnotherProbe() {
        MutableClock clock = new MutableClock(
                Instant.parse("2026-11-28T10:00:00Z")
        );

        CircuitBreaker breaker = new CircuitBreaker(
                1, Duration.ofSeconds(10), clock
        );

        CircuitBreakerPermit first =
                breaker.tryAcquirePermission().orElseThrow();

        breaker.recordFailure(first);
        assertEquals(CircuitBreakerState.OPEN, breaker.getState());

        clock.advance(Duration.ofSeconds(10));

        CircuitBreakerPermit probe =
                breaker.tryAcquirePermission().orElseThrow();

        assertTrue(probe.probe());
        assertTrue(breaker.tryAcquirePermission().isEmpty());

        breaker.recordIgnored(probe);

        assertEquals(CircuitBreakerState.HALF_OPEN, breaker.getState());

        CircuitBreakerPermit nextProbe =
                breaker.tryAcquirePermission().orElseThrow();

        assertTrue(nextProbe.probe());

        breaker.recordIgnored(nextProbe);
    }

    @Test
    void concurrentRequests_shouldAllowOnlyOneHalfOpenProbe()
            throws Exception {

        MutableClock clock = new MutableClock(
                Instant.parse("2026-11-28T10:00:00Z")
        );

        CircuitBreaker breaker = new CircuitBreaker(
                1,
                Duration.ofSeconds(10),
                clock
        );

        CircuitBreakerPermit first =
                breaker.tryAcquirePermission().orElseThrow();

        breaker.recordFailure(first);

        clock.advance(Duration.ofSeconds(10));

        int threadCount = 10;

        ExecutorService executor =
                Executors.newFixedThreadPool(threadCount);

        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<Optional<CircuitBreakerPermit>>> futures =
                    new ArrayList<>();

            for (int i = 0; i < threadCount; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();

                    return breaker.tryAcquirePermission();
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            int granted = 0;
            CircuitBreakerPermit probe = null;

            for (Future<Optional<CircuitBreakerPermit>> future : futures) {
                Optional<CircuitBreakerPermit> permission =
                        future.get(5, TimeUnit.SECONDS);

                if (permission.isPresent()) {
                    granted++;
                    probe = permission.get();
                }
            }

            assertEquals(1, granted);
            assertNotNull(probe);
            assertTrue(probe.probe());

            assertEquals(
                    CircuitBreakerState.HALF_OPEN,
                    breaker.getState()
            );

            breaker.recordIgnored(probe);

        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentRecordingSamePermit_shouldCountOnlyOnce()
            throws Exception {

        CircuitBreaker breaker = new CircuitBreaker(
                2,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        CircuitBreakerPermit permit =
                breaker.tryAcquirePermission().orElseThrow();

        int threadCount = 10;

        ExecutorService executor =
                Executors.newFixedThreadPool(threadCount);

        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<?>> futures = new ArrayList<>();

            for (int i = 0; i < threadCount; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();

                    breaker.recordFailure(permit);
                    return null;
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            for (Future<?> future : futures) {
                future.get(5, TimeUnit.SECONDS);
            }

            // Nếu lỗi bị tính hai lần, breaker đã OPEN.
            assertEquals(
                    CircuitBreakerState.CLOSED,
                    breaker.getState()
            );

            // Một permit mới với một failure nữa mới làm OPEN.
            CircuitBreakerPermit next =
                    breaker.tryAcquirePermission().orElseThrow();

            breaker.recordFailure(next);

            assertEquals(
                    CircuitBreakerState.OPEN,
                    breaker.getState()
            );

        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }
}
