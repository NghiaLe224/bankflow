
package com.bankflow.payment.entity;

import com.bankflow.payment.domain.PaymentStatus;
import com.bankflow.payment.repository.PaymentRepository;
import com.bankflow.transfer.enums.Currency;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PaymentRecoveryPersistenceIntegrationTest {

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void recoveryMetadata_shouldPersistAcrossCommittedTransactions() {
        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        String merchantReference =
                "PAY-RECOVERY-IT-" + UUID.randomUUID();

        Instant nextRetryAt =
                Instant.parse("2026-12-02T10:30:00Z");

        Long paymentId = transaction.execute(status -> {
            PaymentEntity payment = PaymentEntity.createPending(
                    new BigDecimal("100000.00"),
                    Currency.VND,
                    merchantReference
            );

            payment.markUnknown();

            PaymentEntity saved =
                    paymentRepository.saveAndFlush(payment);

            return saved.getId();
        });

        assertNotNull(paymentId);

        try {
            transaction.executeWithoutResult(status -> {
                PaymentEntity payment = paymentRepository
                        .findById(paymentId)
                        .orElseThrow();

                assertEquals(0, payment.getRecoveryAttempts());
                assertNull(payment.getNextRetryAt());

                payment.recordUnresolvedRecovery(nextRetryAt);

                entityManager.flush();

                entityManager.clear();

                PaymentEntity reloaded = paymentRepository
                        .findById(paymentId)
                        .orElseThrow();

                assertEquals(1, reloaded.getRecoveryAttempts());
                assertEquals(nextRetryAt, reloaded.getNextRetryAt());
                assertEquals(PaymentStatus.UNKNOWN, reloaded.getStatus());
            });

            transaction.executeWithoutResult(status -> {
                PaymentEntity persisted = paymentRepository
                        .findById(paymentId)
                        .orElseThrow();

                assertEquals(1, persisted.getRecoveryAttempts());
                assertEquals(nextRetryAt, persisted.getNextRetryAt());
                assertEquals(PaymentStatus.UNKNOWN, persisted.getStatus());
            });

        } finally {
            paymentRepository.deleteById(paymentId);
        }
    }
}
