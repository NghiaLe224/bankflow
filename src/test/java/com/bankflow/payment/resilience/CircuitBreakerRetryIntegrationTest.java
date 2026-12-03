
package com.bankflow.payment.resilience;

import com.bankflow.common.exception.CircuitBreakerOpenException;
import com.bankflow.common.exception.TransientProviderException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CircuitBreakerRetryIntegrationTest {

    @Test
    void transientFailure_thenSuccess_shouldRetryAndReturnResult() {
        // Arrange
        CircuitBreaker breaker = new CircuitBreaker(
                3, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerExecutor circuitExecutor =
                new CircuitBreakerExecutor(breaker);

        RetryExecutor retryExecutor = new RetryExecutor(
                3,
                retryNumber -> 0L,
                millis -> {}
        );

        AtomicInteger providerCalls = new AtomicInteger();

        // Act
        String result = retryExecutor.execute(
                () -> circuitExecutor.execute(
                        () -> {
                            int attempt = providerCalls.incrementAndGet();

                            if (attempt == 1) {
                                throw new TransientProviderException(
                                        "Temporary provider failure"
                                );
                            }

                            return "SUCCESS";
                        },
                        e -> e instanceof TransientProviderException
                ),
                e -> e instanceof TransientProviderException
        );

        // Assert
        assertEquals("SUCCESS", result);
        assertEquals(2, providerCalls.get());
        assertEquals(CircuitBreakerState.CLOSED, breaker.getState());
    }

    @Test
    void breakerOpensDuringRetry_shouldStopFurtherProviderCalls() {
        // Arrange
        CircuitBreaker breaker = new CircuitBreaker(
                2, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerExecutor circuitExecutor =
                new CircuitBreakerExecutor(breaker);

        RetryExecutor retryExecutor = new RetryExecutor(
                3,
                retryNumber -> 0L,
                millis -> {}
        );

        AtomicInteger providerCalls = new AtomicInteger();

        // Act & Assert
        assertThrows(
                CircuitBreakerOpenException.class,
                () -> retryExecutor.execute(
                        () -> circuitExecutor.execute(
                                () -> {
                                    providerCalls.incrementAndGet();

                                    throw new TransientProviderException(
                                            "Provider unavailable"
                                    );
                                },
                                e -> e instanceof TransientProviderException
                        ),
                        e -> e instanceof TransientProviderException
                )
        );

        assertEquals(2, providerCalls.get());
        assertEquals(CircuitBreakerState.OPEN, breaker.getState());
    }

    @Test
    void nonRetryableFailure_shouldStopAfterOneAttempt() {
        // Arrange
        CircuitBreaker breaker = new CircuitBreaker(
                2, Duration.ofSeconds(10), Clock.systemUTC()
        );

        CircuitBreakerExecutor circuitExecutor =
                new CircuitBreakerExecutor(breaker);

        RetryExecutor retryExecutor = new RetryExecutor(
                3,
                retryNumber -> 0L,
                millis -> {}
        );

        AtomicInteger providerCalls = new AtomicInteger();

        // Act & Assert
        assertThrows(
                IllegalArgumentException.class,
                () -> retryExecutor.execute(
                        () -> circuitExecutor.execute(
                                () -> {
                                    providerCalls.incrementAndGet();

                                    throw new IllegalArgumentException(
                                            "Invalid reference"
                                    );
                                },
                                e -> e instanceof TransientProviderException
                        ),
                        e -> e instanceof TransientProviderException
                )
        );

        assertEquals(1, providerCalls.get());
        assertEquals(CircuitBreakerState.CLOSED, breaker.getState());
    }
}
