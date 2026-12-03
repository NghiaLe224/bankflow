package com.bankflow.payment.resilience;

import com.bankflow.common.exception.CircuitBreakerOpenException;

import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

public final class CircuitBreakerExecutor {

    private final CircuitBreaker circuitBreaker;

    public CircuitBreakerExecutor(CircuitBreaker circuitBreaker) {
        this.circuitBreaker = Objects.requireNonNull(
                circuitBreaker,
                "circuitBreaker"
        );
    }

    public <T> T execute(
            Supplier<T> operation,
            Predicate<RuntimeException> countedFailure
    ) {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(countedFailure, "countedFailure");

        CircuitBreakerPermit permit = circuitBreaker
                .tryAcquirePermission()
                .orElseThrow(CircuitBreakerOpenException::new);

        boolean recorded = false;

        try {
            T result;

            try {
                result = operation.get();
            } catch (RuntimeException e) {
                boolean counted = countedFailure.test(e);

                if (counted) {
                    circuitBreaker.recordFailure(permit);
                } else {
                    circuitBreaker.recordIgnored(permit);
                }

                recorded = true;
                throw e;
            }

            circuitBreaker.recordSuccess(permit);
            recorded = true;

            return result;

        } finally {
            if (!recorded) {
                circuitBreaker.recordIgnored(permit);
            }
        }
    }
}