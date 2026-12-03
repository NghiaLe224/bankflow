package com.bankflow.payment.resilience;

public final class CircuitBreakerPermit{
    private final CircuitBreaker owner;
    private final long generation;
    private final boolean probe;

    private boolean completed = false;

    CircuitBreakerPermit(CircuitBreaker owner, long generation, boolean probe) {
        this.owner = owner;
        this.generation = generation;
        this.probe = probe;
    }

    public long generation() {
        return generation;
    }

    public boolean probe() {
        return probe;
    }

    boolean belongsTo(CircuitBreaker circuitBreaker) {
        return owner == circuitBreaker;
    }

    boolean markCompleted() {
        if (completed) {
            return false;
        }

        completed = true;
        return true;
    }
}
