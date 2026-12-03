package com.bankflow.config;

import com.bankflow.payment.provider.PaymentProvider;
import com.bankflow.payment.resilience.CircuitBreakerExecutor;
import com.bankflow.payment.resilience.ResilientPaymentStatusClient;
import com.bankflow.payment.resilience.RetryExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ResilientPaymentStatus {
    @Bean
    public ResilientPaymentStatusClient resilientPaymentStatusClient(
            PaymentProvider paymentProvider,
            RetryExecutor retryExecutor,
            CircuitBreakerExecutor circuitBreakerExecutor
    ) {
        return new ResilientPaymentStatusClient(
                paymentProvider, retryExecutor, circuitBreakerExecutor);
    }
}
