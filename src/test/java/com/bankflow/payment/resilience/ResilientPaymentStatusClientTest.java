
package com.bankflow.payment.resilience;

import com.bankflow.common.exception.CircuitBreakerOpenException;
import com.bankflow.common.exception.TransientProviderException;
import com.bankflow.payment.provider.PaymentProvider;
import com.bankflow.payment.provider.ProviderPaymentResult;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResilientPaymentStatusClientTest {

    private static final String MERCHANT_REFERENCE = "PAY-001";

    private RetryExecutor newRetryExecutor() {
        return new RetryExecutor(
                3,
                retryNumber -> 0L,
                millis -> {}
        );
    }

    private ResilientPaymentStatusClient newClient(
            PaymentProvider provider,
            CircuitBreaker breaker
    ) {
        return new ResilientPaymentStatusClient(
                provider,
                newRetryExecutor(),
                new CircuitBreakerExecutor(breaker)
        );
    }

    @Test
    void blankMerchantReference_shouldRejectWithoutCallingProvider() {
        // Arrange
        PaymentProvider provider = mock(PaymentProvider.class);

        CircuitBreaker breaker = new CircuitBreaker(
                2,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        ResilientPaymentStatusClient client =
                newClient(provider, breaker);

        // Act & Assert
        assertThrows(
                IllegalArgumentException.class,
                () -> client.getStatus(" ")
        );

        verifyNoInteractions(provider);

        assertEquals(
                CircuitBreakerState.CLOSED,
                breaker.getState()
        );
    }

    @Test
    void transientFailureThenSuccess_shouldRetryAndReturnProviderResult() {
        // Arrange
        PaymentProvider provider = mock(PaymentProvider.class);

        CircuitBreaker breaker = new CircuitBreaker(
                3,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        ResilientPaymentStatusClient client =
                newClient(provider, breaker);

        ProviderPaymentResult expectedResult =
                mock(ProviderPaymentResult.class);

        when(provider.getStatus(MERCHANT_REFERENCE))
                .thenThrow(
                        new TransientProviderException(
                                "Temporary provider failure"
                        )
                )
                .thenReturn(expectedResult);

        // Act
        ProviderPaymentResult actualResult =
                client.getStatus(MERCHANT_REFERENCE);

        // Assert
        assertSame(expectedResult, actualResult);

        verify(provider, times(2))
                .getStatus(MERCHANT_REFERENCE);

        verifyNoMoreInteractions(provider);

        assertEquals(
                CircuitBreakerState.CLOSED,
                breaker.getState()
        );
    }

    @Test
    void openCircuit_shouldRejectWithoutCallingProviderAgain() {
        // Arrange
        PaymentProvider provider = mock(PaymentProvider.class);

        CircuitBreaker breaker = new CircuitBreaker(
                1,
                Duration.ofSeconds(10),
                Clock.systemUTC()
        );

        ResilientPaymentStatusClient client =
                newClient(provider, breaker);

        when(provider.getStatus(MERCHANT_REFERENCE))
                .thenThrow(
                        new TransientProviderException(
                                "Provider unavailable"
                        )
                );

        // Act: Lần gọi đầu làm Circuit Breaker chuyển OPEN.
        assertThrows(
                CircuitBreakerOpenException.class,
                () -> client.getStatus(MERCHANT_REFERENCE)
        );

        assertEquals(
                CircuitBreakerState.OPEN,
                breaker.getState()
        );

        // Act: Lần gọi thứ hai bị chặn ngay.
        assertThrows(
                CircuitBreakerOpenException.class,
                () -> client.getStatus(MERCHANT_REFERENCE)
        );

        // Assert: Provider thực tế chỉ được gọi một lần.
        verify(provider, times(1))
                .getStatus(MERCHANT_REFERENCE);

        verifyNoMoreInteractions(provider);
    }
}
