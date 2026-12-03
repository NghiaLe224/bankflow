
package com.bankflow.payment.resilience;

import com.bankflow.common.exception.TransientProviderException;
import com.bankflow.payment.provider.PaymentProvider;
import com.bankflow.payment.provider.ProviderPaymentResult;

import java.util.Objects;

public final class ResilientPaymentStatusClient {

    private final PaymentProvider paymentProvider;
    private final RetryExecutor retryExecutor;
    private final CircuitBreakerExecutor circuitBreakerExecutor;

    public ResilientPaymentStatusClient(
            PaymentProvider paymentProvider,
            RetryExecutor retryExecutor,
            CircuitBreakerExecutor circuitBreakerExecutor
    ) {
        this.paymentProvider = Objects.requireNonNull(paymentProvider);
        this.retryExecutor = Objects.requireNonNull(retryExecutor);
        this.circuitBreakerExecutor =
                Objects.requireNonNull(circuitBreakerExecutor);
    }

    public ProviderPaymentResult getStatus(String merchantReference) {
        if (merchantReference == null
                || merchantReference.isBlank()) {
            throw new IllegalArgumentException(
                    "merchantReference must not be blank"
            );
        }

        return retryExecutor.execute(
                () -> circuitBreakerExecutor.execute(
                        () -> paymentProvider.getStatus(merchantReference),
                        e -> e instanceof TransientProviderException
                ),
                e -> e instanceof TransientProviderException
        );
    }
}
