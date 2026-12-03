package com.bankflow.config;

import com.bankflow.payment.recovery.RecoveryRetryPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.Duration;

@Configuration
public class PaymentRecoveryConfig {

    @Bean
    public RecoveryRetryPolicy recoveryRetryPolicy() {
        return new RecoveryRetryPolicy(
                Clock.systemUTC(),
                Duration.ofSeconds(30),
                Duration.ofSeconds(60)
        );
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}