package com.bankflow.common.exception;

public class CircuitBreakerOpenException extends RuntimeException {

    public CircuitBreakerOpenException() {
        super("Circuit breaker is open; operation rejected");
    }
}
