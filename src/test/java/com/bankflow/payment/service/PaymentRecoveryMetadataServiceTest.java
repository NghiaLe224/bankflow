
package com.bankflow.payment.service;

import com.bankflow.common.exception.PaymentNotFoundException;
import com.bankflow.payment.entity.PaymentEntity;
import com.bankflow.payment.repository.PaymentRepository;
import com.bankflow.transfer.enums.Currency;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentRecoveryMetadataServiceTest {

    @Mock
    private PaymentRepository paymentRepository;

    private PaymentRecoveryMetadataService service;

    private static final Long PAYMENT_ID = 101L;

    @BeforeEach
    void setUp() {
        service = new PaymentRecoveryMetadataService(
                paymentRepository
        );
    }

    private PaymentEntity unknownPayment() {
        PaymentEntity payment = PaymentEntity.createPending(
                new BigDecimal("100000.00"),
                Currency.VND,
                "PAY-RECOVERY-101"
        );

        payment.markUnknown();
        return payment;
    }

    @Test
    void unknownPayment_shouldRecordNextRecovery() {
        PaymentEntity payment = unknownPayment();

        Instant nextRetryAt =
                Instant.parse("2026-12-02T11:00:00Z");

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        service.recordUnresolved(PAYMENT_ID, nextRetryAt);

        assertEquals(1, payment.getRecoveryAttempts());
        assertEquals(nextRetryAt, payment.getNextRetryAt());

        verify(paymentRepository).findById(PAYMENT_ID);
        verifyNoMoreInteractions(paymentRepository);
    }

    @Test
    void missingPayment_shouldThrowNotFound() {
        Instant nextRetryAt =
                Instant.parse("2026-12-02T11:00:00Z");

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.empty());

        assertThrows(
                PaymentNotFoundException.class,
                () -> service.recordUnresolved(
                        PAYMENT_ID,
                        nextRetryAt
                )
        );

        verify(paymentRepository).findById(PAYMENT_ID);
        verifyNoMoreInteractions(paymentRepository);
    }

    @Test
    void pendingPayment_shouldRejectRecovery() {
        PaymentEntity payment = PaymentEntity.createPending(
                new BigDecimal("100000.00"),
                Currency.VND,
                "PAY-PENDING-101"
        );

        Instant nextRetryAt =
                Instant.parse("2026-12-02T11:00:00Z");

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        assertThrows(
                IllegalStateException.class,
                () -> service.recordUnresolved(
                        PAYMENT_ID,
                        nextRetryAt
                )
        );

        assertEquals(0, payment.getRecoveryAttempts());
        assertNull(payment.getNextRetryAt());
    }

    @Test
    void invalidRetryTime_shouldNotMutatePayment() {
        PaymentEntity payment = unknownPayment();

        Instant originalTime =
                Instant.parse("2026-12-02T11:00:00Z");

        Instant earlierTime =
                Instant.parse("2026-12-02T10:30:00Z");

        payment.recordUnresolvedRecovery(originalTime);

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.recordUnresolved(
                        PAYMENT_ID,
                        earlierTime
                )
        );

        assertEquals(1, payment.getRecoveryAttempts());
        assertEquals(originalTime, payment.getNextRetryAt());
    }

    @Test
    void nullRetryTime_shouldRejectBeforeDatabaseAccess() {
        assertThrows(
                NullPointerException.class,
                () -> service.recordUnresolved(PAYMENT_ID, null)
        );

        verifyNoInteractions(paymentRepository);
    }

    @Test
    void nullPaymentId_shouldRejectBeforeDatabaseAccess() {
        Instant nextRetryAt =
                Instant.parse("2026-12-02T11:00:00Z");

        assertThrows(
                NullPointerException.class,
                () -> service.recordUnresolved(null, nextRetryAt)
        );

        verifyNoInteractions(paymentRepository);
    }

    @Test
    void deferredRecovery_shouldScheduleWithoutIncrementingAttempts() {
        PaymentEntity payment = unknownPayment();

        Instant nextRetryAt =
                Instant.parse("2026-12-02T11:00:00Z");

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        service.scheduleDeferred(PAYMENT_ID, nextRetryAt);

        assertEquals(nextRetryAt, payment.getNextRetryAt());
        assertEquals(0, payment.getRecoveryAttempts());
    }

    @Test
    void deferredRecovery_shouldRejectPendingPayment() {
        PaymentEntity payment = PaymentEntity.createPending(
                new BigDecimal("100000.00"),
                Currency.VND,
                "PAY-DEFERRED-101"
        );

        Instant nextRetryAt =
                Instant.parse("2026-12-02T11:00:00Z");

        when(paymentRepository.findById(PAYMENT_ID))
                .thenReturn(Optional.of(payment));

        assertThrows(
                IllegalStateException.class,
                () -> service.scheduleDeferred(
                        PAYMENT_ID,
                        nextRetryAt
                )
        );

        assertNull(payment.getNextRetryAt());
        assertEquals(0, payment.getRecoveryAttempts());
    }
}
