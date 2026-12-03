package com.bankflow.payment.resilience;

import com.bankflow.common.exception.CircuitBreakerOpenException;
import com.bankflow.common.exception.TransientProviderException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

public class CircuitBreakerExecutorTest {

    @Test
    void successfulOperation_shouldReturnResult() {
        CircuitBreaker breaker = new CircuitBreaker(
                2, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerExecutor executor =
                new CircuitBreakerExecutor(breaker);

        String result = executor.execute(
                () -> "SUCCESS",
                e -> e instanceof TransientProviderException
        );

        assertEquals("SUCCESS", result);
        assertEquals(CircuitBreakerState.CLOSED, breaker.getState());
    }

    @Test
    void countedFailure_shouldOpenCircuitWhenThresholdReached() {
        CircuitBreaker breaker = new CircuitBreaker(
                1, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerExecutor executor =
                new CircuitBreakerExecutor(breaker);

        assertThrows(
                TransientProviderException.class,
                () -> executor.execute(
                        () -> {
                            throw new TransientProviderException("Provider unavailable");
                        },
                        e -> e instanceof TransientProviderException
                )
        );

        assertEquals(CircuitBreakerState.OPEN, breaker.getState());
    }

    @Test
    void nonCountedFailure_shouldKeepCircuitClosed() {
        CircuitBreaker breaker = new CircuitBreaker(
                1, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerExecutor executor =
                new CircuitBreakerExecutor(breaker);

        assertThrows(
                IllegalArgumentException.class,
                () -> executor.execute(
                        () -> {
                            throw new IllegalArgumentException("Invalid request");
                        },
                        e -> e instanceof TransientProviderException
                )
        );

        assertEquals(CircuitBreakerState.CLOSED, breaker.getState());
    }

    @Test
    void classifierThrows_shouldReleaseHalfOpenProbe() {
        MutableClock clock = new MutableClock(
                Instant.parse("2026-11-28T10:00:00Z")
        );

        CircuitBreaker breaker = new CircuitBreaker(
                1, Duration.ofSeconds(10), clock
        );

        CircuitBreakerPermit first =
                breaker.tryAcquirePermission().orElseThrow();

        breaker.recordFailure(first);

        clock.advance(Duration.ofSeconds(10));

        CircuitBreakerExecutor executor =
                new CircuitBreakerExecutor(breaker);

        assertThrows(
                IllegalStateException.class,
                () -> executor.execute(
                        () -> {
                            throw new IllegalArgumentException("Invalid request");
                        },
                        e -> {
                            throw new IllegalStateException("Classifier failed");
                        }
                )
        );

        assertEquals(CircuitBreakerState.HALF_OPEN, breaker.getState());

        CircuitBreakerPermit nextProbe =
                breaker.tryAcquirePermission().orElseThrow();

        assertTrue(nextProbe.probe());
        breaker.recordIgnored(nextProbe);
    }

    @Test
    void openBreaker_shouldRejectWithoutCallingOperation() {
        CircuitBreaker breaker = new CircuitBreaker(
                1, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerPermit first =
                breaker.tryAcquirePermission().orElseThrow();

        breaker.recordFailure(first);

        CircuitBreakerExecutor executor =
                new CircuitBreakerExecutor(breaker);

        AtomicBoolean called = new AtomicBoolean(false);

        assertThrows(
                CircuitBreakerOpenException.class,
                () -> executor.execute(
                        () -> {
                            called.set(true);
                            return "SUCCESS";
                        },
                        e -> true
                )
        );

        assertFalse(called.get());
    }

    @Test
    void nonCountedFailureInHalfOpen_shouldAllowAnotherProbe() {
        MutableClock clock = new MutableClock(
                Instant.parse("2026-11-28T10:00:00Z")
        );

        CircuitBreaker breaker = new CircuitBreaker(
                1, Duration.ofSeconds(10), clock
        );

        CircuitBreakerPermit first =
                breaker.tryAcquirePermission().orElseThrow();

        breaker.recordFailure(first);

        clock.advance(Duration.ofSeconds(10));

        CircuitBreakerExecutor executor =
                new CircuitBreakerExecutor(breaker);

        assertThrows(
                IllegalArgumentException.class,
                () -> executor.execute(
                        () -> {
                            throw new IllegalArgumentException("Invalid request");
                        },
                        e -> false
                )
        );

        assertEquals(CircuitBreakerState.HALF_OPEN, breaker.getState());

        CircuitBreakerPermit nextProbe =
                breaker.tryAcquirePermission().orElseThrow();

        assertTrue(nextProbe.probe());
        breaker.recordIgnored(nextProbe);
    }

    @Test
    void countedFailureInHalfOpen_shouldReopenCircuit() {
        MutableClock clock = new MutableClock(
                Instant.parse("2026-11-28T10:00:00Z")
        );

        CircuitBreaker breaker = new CircuitBreaker(
                1, Duration.ofSeconds(10), clock
        );

        CircuitBreakerPermit first =
                breaker.tryAcquirePermission().orElseThrow();

        breaker.recordFailure(first);

        clock.advance(Duration.ofSeconds(10));

        CircuitBreakerExecutor executor =
                new CircuitBreakerExecutor(breaker);

        assertThrows(
                TransientProviderException.class,
                () -> executor.execute(
                        () -> {
                            throw new TransientProviderException(
                                    "Provider still unavailable"
                            );
                        },
                        e -> e instanceof TransientProviderException
                )
        );

        assertEquals(CircuitBreakerState.OPEN, breaker.getState());
        assertTrue(breaker.tryAcquirePermission().isEmpty());
    }

    @Test
    void operationThrowsError_shouldReleaseHalfOpenProbe() {
        MutableClock clock = new MutableClock(
                Instant.parse("2026-11-28T10:00:00Z")
        );

        CircuitBreaker breaker = new CircuitBreaker(
                1, Duration.ofSeconds(10), clock
        );

        CircuitBreakerPermit first =
                breaker.tryAcquirePermission().orElseThrow();

        breaker.recordFailure(first);

        clock.advance(Duration.ofSeconds(10));

        CircuitBreakerExecutor executor =
                new CircuitBreakerExecutor(breaker);

        AssertionError originalError =
                new AssertionError("Unexpected failure");

        AssertionError actualError = assertThrows(
                AssertionError.class,
                () -> executor.execute(
                        () -> {
                            throw originalError;
                        },
                        e -> true
                )
        );

        assertSame(originalError, actualError);
        assertEquals(CircuitBreakerState.HALF_OPEN, breaker.getState());

        CircuitBreakerPermit nextProbe =
                breaker.tryAcquirePermission().orElseThrow();

        assertTrue(nextProbe.probe());

        breaker.recordIgnored(nextProbe);
    }
}
