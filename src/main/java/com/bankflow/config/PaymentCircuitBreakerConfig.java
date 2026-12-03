
package com.bankflow.config;

import com.bankflow.payment.resilience.CircuitBreaker;
import com.bankflow.payment.resilience.CircuitBreakerExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.Duration;

@Configuration
public class PaymentCircuitBreakerConfig {

    @Bean
    public CircuitBreaker paymentStatusCircuitBreaker() {
        return new CircuitBreaker(
                3,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );
    }

    @Bean
    public CircuitBreakerExecutor circuitBreakerExecutor(
            CircuitBreaker paymentStatusCircuitBreaker
    ) {
        return new CircuitBreakerExecutor(
                paymentStatusCircuitBreaker
        );
    }
}
