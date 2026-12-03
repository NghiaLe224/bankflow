package com.bankflow.payment.resilience;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public final class CircuitBreaker {

    // Configuration
    private final int failureThreshold;
    private final Duration openDuration;
    private final Clock clock;

    // Runtime state
    private CircuitBreakerState state = CircuitBreakerState.CLOSED;
    private int consecutiveFailures = 0;
    private Instant openedAt;
    private boolean probeInFlight = false;
    private long generation = 0;

    public CircuitBreaker(
            int failureThreshold,
            Duration openDuration,
            Clock clock
    ) {
        if (failureThreshold <= 0) {
            throw new IllegalArgumentException(
                    "failureThreshold must be greater than 0"
            );
        }

        if (openDuration == null
                || openDuration.isZero()
                || openDuration.isNegative()) {
            throw new IllegalArgumentException(
                    "openDuration must be positive"
            );
        }

        this.failureThreshold = failureThreshold;
        this.openDuration = openDuration;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public synchronized CircuitBreakerState getState() {
        return state;
    }

    public synchronized Optional<CircuitBreakerPermit> tryAcquirePermission() {
        if(state == CircuitBreakerState.CLOSED) {
            return Optional.of(
                    new CircuitBreakerPermit(this, generation, false));
        }

        if(state == CircuitBreakerState.OPEN) {
            Instant now = clock.instant();
            if(now.isBefore(openedAt.plus(openDuration))) {
                return Optional.empty();
            }
            state = CircuitBreakerState.HALF_OPEN;
            generation++;
        }

        if(state == CircuitBreakerState.HALF_OPEN) {
            if(probeInFlight) {
                return Optional.empty();
            }
            probeInFlight = true;
            return Optional.of(new CircuitBreakerPermit(this, generation, true));
        }

        throw new IllegalStateException("Unexpected circuit breaker state");
    }

    private boolean validateAndComplete(CircuitBreakerPermit permit) {
        Objects.requireNonNull(permit, "permit");

        if(!permit.belongsTo(this)) {
            throw new IllegalArgumentException("Permit belongs to another circuit breaker");
        }

        if(!permit.markCompleted()) {
            return false;
        }

        return permit.generation() == generation;
    }

    public synchronized void recordSuccess(
            CircuitBreakerPermit permit
    ) {
        if (!validateAndComplete(permit)) {
            return;
        }

        if (state == CircuitBreakerState.CLOSED && !permit.probe()) {
            consecutiveFailures = 0;
            return;
        }

        if (state == CircuitBreakerState.HALF_OPEN && permit.probe()) {
            state = CircuitBreakerState.CLOSED;
            consecutiveFailures = 0;
            openedAt = null;
            probeInFlight = false;
            generation++;
            return;
        }

        throw new IllegalStateException(
                "Permit is incompatible with circuit breaker state"
        );
    }

    public synchronized void recordFailure(CircuitBreakerPermit permit) {
        if(!validateAndComplete(permit)) {
            return;
        }

        if(state == CircuitBreakerState.CLOSED && !permit.probe()) {
            consecutiveFailures++;
            if(consecutiveFailures >= failureThreshold) {
                transitionToOpen();
            }
            return;
        }

        if(state == CircuitBreakerState.HALF_OPEN && permit.probe()) {
            transitionToOpen();
            return;
        }

        throw new IllegalStateException(
                "Permit is incompatible with circuit breaker state"
        );
    }

    private void transitionToOpen() {
        state = CircuitBreakerState.OPEN;
        openedAt = clock.instant();
        probeInFlight = false;
        generation++;
    }

    public synchronized void recordIgnored(CircuitBreakerPermit permit) {
        if (!validateAndComplete(permit)) {
            return;
        }

        if (state == CircuitBreakerState.CLOSED && !permit.probe()) {
            return;
        }

        if (state == CircuitBreakerState.HALF_OPEN && permit.probe()) {
            probeInFlight = false;
            return;
        }

        throw new IllegalStateException(
                "Permit is incompatible with circuit breaker state"
        );
    }
}
