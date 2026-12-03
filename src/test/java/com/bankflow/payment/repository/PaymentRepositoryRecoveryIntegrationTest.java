
package com.bankflow.payment.repository;

import com.bankflow.payment.domain.PaymentStatus;
import com.bankflow.payment.entity.PaymentEntity;
import com.bankflow.payment.provider.ProviderPaymentResult;
import com.bankflow.payment.provider.ProviderPaymentStatus;
import com.bankflow.transfer.enums.Currency;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PaymentRepositoryRecoveryIntegrationTest {

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final Instant NOW =
            Instant.parse("2026-12-02T10:00:00Z");

    private static final Instant CUTOFF =
            NOW.minusSeconds(5 * 60);

    private final List<Long> createdPaymentIds =
            new ArrayList<>();

    private Long createPayment(
            PaymentStatus status,
            Instant updatedAt,
            Instant nextRetryAt
    ) {
        PaymentEntity payment = PaymentEntity.createPending(
                new BigDecimal("100000.00"),
                Currency.VND,
                "PAY-RECOVERY-" + UUID.randomUUID()
        );

        switch (status) {
            case UNKNOWN -> payment.markUnknown();

            case SUCCESS -> payment.applyProviderResult(
                    new ProviderPaymentResult(
                            "PROVIDER-" + UUID.randomUUID(),
                            ProviderPaymentStatus.SUCCESS
                    )
            );

            case FAILED -> payment.applyProviderResult(
                    new ProviderPaymentResult(
                            "PROVIDER-" + UUID.randomUUID(),
                            ProviderPaymentStatus.FAILED
                    )
            );

            case PENDING -> {
            }
        }

        Long id = paymentRepository
                .saveAndFlush(payment)
                .getId();

        createdPaymentIds.add(id);

        jdbcTemplate.update(
                """
                UPDATE payments
                SET updated_at = ?,
                    next_retry_at = ?
                WHERE id = ?
                """,
                OffsetDateTime.ofInstant(
                        updatedAt, ZoneOffset.UTC
                ),
                nextRetryAt == null
                        ? null
                        : OffsetDateTime.ofInstant(
                        nextRetryAt, ZoneOffset.UTC
                ),
                id
        );

        return id;
    }

    private List<PaymentEntity> findBatch(int batchSize) {
        return paymentRepository.findEligibleRecoveryBatch(
                PaymentStatus.UNKNOWN,
                OffsetDateTime.ofInstant(CUTOFF, ZoneOffset.UTC),
                NOW,
                PageRequest.of(0, batchSize)
        );
    }

    private List<Long> findIds(int batchSize) {
        return findBatch(batchSize).stream()
                .map(PaymentEntity::getId)
                .toList();
    }

    @AfterEach
    void cleanup() {
        paymentRepository.deleteAllById(createdPaymentIds);
        createdPaymentIds.clear();
    }

    @Test
    void overdueRetry_shouldBeEligible() {
        Long id = createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(60),
                NOW.minusSeconds(10)
        );

        assertEquals(List.of(id), findIds(50));
    }

    @Test
    void retryAtExactlyNow_shouldBeEligible() {
        Long id = createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(30),
                NOW
        );

        assertEquals(List.of(id), findIds(50));
    }

    @Test
    void futureRetry_shouldNotBeEligible() {
        createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(600),
                NOW.plusSeconds(60)
        );

        assertTrue(findBatch(50).isEmpty());
    }

    @Test
    void nullRetryTimeAfterGracePeriod_shouldBeEligible() {
        Long id = createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(600),
                null
        );

        assertEquals(List.of(id), findIds(50));
    }

    @Test
    void nullRetryTimeBeforeGracePeriod_shouldNotBeEligible() {
        createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(120),
                null
        );

        assertTrue(findBatch(50).isEmpty());
    }

    @Test
    void nullRetryTimeAtExactCutoff_shouldBeEligible() {
        Long id = createPayment(
                PaymentStatus.UNKNOWN,
                CUTOFF,
                null
        );

        assertEquals(List.of(id), findIds(50));
    }

    @Test
    void nonUnknownPayments_shouldBeExcluded() {
        Instant oldTime = NOW.minusSeconds(600);

        createPayment(PaymentStatus.SUCCESS, oldTime, null);
        createPayment(PaymentStatus.FAILED, oldTime, null);
        createPayment(PaymentStatus.PENDING, oldTime, null);

        Long unknownId = createPayment(
                PaymentStatus.UNKNOWN,
                oldTime,
                null
        );

        assertEquals(List.of(unknownId), findIds(50));
    }

    @Test
    void batchSize_shouldLimitNumberOfResults() {
        Instant oldTime = NOW.minusSeconds(600);

        for (int i = 0; i < 10; i++) {
            createPayment(
                    PaymentStatus.UNKNOWN,
                    oldTime,
                    null
            );
        }

        List<PaymentEntity> results = findBatch(3);

        assertEquals(3, results.size());
        assertTrue(results.stream()
                .allMatch(p -> p.getStatus() == PaymentStatus.UNKNOWN));
    }

    @Test
    void sameUpdatedAt_shouldOrderByIdAscending() {
        Instant sameTime = NOW.minusSeconds(600);

        Long firstId = createPayment(
                PaymentStatus.UNKNOWN,
                sameTime,
                null
        );

        Long secondId = createPayment(
                PaymentStatus.UNKNOWN,
                sameTime,
                null
        );

        Long thirdId = createPayment(
                PaymentStatus.UNKNOWN,
                sameTime,
                null
        );

        assertEquals(
                List.of(firstId, secondId, thirdId),
                findIds(50)
        );
    }

    @Test
    void mixedPayments_shouldFilterOrderAndLimitCorrectly() {
        Long oldestEligible = createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(900),
                null
        );

        Long secondEligible = createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(800),
                NOW.minusSeconds(10)
        );

        Long thirdEligible = createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(700),
                NOW
        );

        createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(1000),
                NOW.plusSeconds(100)
        );

        createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(60),
                null
        );

        createPayment(
                PaymentStatus.SUCCESS,
                NOW.minusSeconds(1100),
                null
        );

        assertEquals(
                List.of(oldestEligible, secondEligible),
                findIds(2)
        );

        assertEquals(
                List.of(
                        oldestEligible,
                        secondEligible,
                        thirdEligible
                ),
                findIds(50)
        );
    }
}
