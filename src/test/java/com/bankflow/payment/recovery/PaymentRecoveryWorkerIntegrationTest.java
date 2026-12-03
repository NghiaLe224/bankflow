
package com.bankflow.payment.recovery;

import com.bankflow.common.exception.TransientProviderException;
import com.bankflow.payment.domain.PaymentStatus;
import com.bankflow.payment.domain.RecoveryOutcome;
import com.bankflow.payment.entity.PaymentEntity;
import com.bankflow.payment.provider.PaymentProvider;
import com.bankflow.payment.provider.ProviderPaymentResult;
import com.bankflow.payment.provider.ProviderPaymentStatus;
import com.bankflow.payment.repository.PaymentRepository;
import com.bankflow.transfer.enums.Currency;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest
@DirtiesContext(
        classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD
)
class PaymentRecoveryWorkerIntegrationTest {

    @Autowired
    private PaymentRecoveryWorker worker;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private PaymentProvider provider;

    @Autowired
    private PaymentRecoveryScheduler scheduler;

    private final List<Long> createdPaymentIds = new ArrayList<>();

    private Long createPayment(PaymentStatus status) {

        PaymentEntity payment = PaymentEntity.createPending(
                new BigDecimal("100000.00"),
                Currency.VND,
                "PAY-WORKER-IT-" + UUID.randomUUID()
        );

        switch (status) {

            case UNKNOWN -> payment.markUnknown();

            case SUCCESS -> payment.applyProviderResult(
                    new ProviderPaymentResult(
                            "PROVIDER-INITIAL-" + UUID.randomUUID(),
                            ProviderPaymentStatus.SUCCESS
                    )
            );

            case FAILED -> payment.applyProviderResult(
                    new ProviderPaymentResult(
                            "PROVIDER-INITIAL-" + UUID.randomUUID(),
                            ProviderPaymentStatus.FAILED
                    )
            );

            case PENDING -> {
                // Initial state.
            }
        }

        Long id = paymentRepository
                .saveAndFlush(payment)
                .getId();

        createdPaymentIds.add(id);

        // Simulate an UNKNOWN payment older than the grace period.
        // Claim eligibility requires updated_at <= now - 5 minutes
        // when next_retry_at is NULL.
        if (status == PaymentStatus.UNKNOWN) {
            jdbcTemplate.update(
                    """
                    UPDATE payments
                    SET updated_at =
                        clock_timestamp() - INTERVAL '10 minutes'
                    WHERE id = ?
                    """,
                    id
            );
        }

        return id;
    }

    private PaymentEntity reload(Long paymentId) {
        return paymentRepository.findById(paymentId)
                .orElseThrow();
    }

    private String merchantRef(Long paymentId) {
        return reload(paymentId).getMerchantReference();
    }

    private UUID storedClaimToken(Long paymentId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT recovery_claim_token
                FROM payments
                WHERE id = ?
                """,
                UUID.class,
                paymentId
        );
    }

    private void makeRetryDue(Long paymentId) {
        jdbcTemplate.update(
                """
                UPDATE payments
                SET next_retry_at =
                    clock_timestamp() - INTERVAL '1 second'
                WHERE id = ?
                """,
                paymentId
        );
    }

    @AfterEach
    void cleanup() {
        try {
            paymentRepository.deleteAllById(createdPaymentIds);
            paymentRepository.flush();
        } finally {
            createdPaymentIds.clear();
        }
    }

    // =========================================================
    // TEST 1 — PROVIDER PENDING -> UNRESOLVED
    // =========================================================

    @Test
    void providerPending_shouldPersistUnresolvedRecovery() {

        Long id = createPayment(PaymentStatus.UNKNOWN);
        String reference = merchantRef(id);

        ProviderPaymentResult pending = new ProviderPaymentResult(
                "PROVIDER-PENDING-001",
                ProviderPaymentStatus.PENDING
        );

        when(provider.getStatus(reference))
                .thenReturn(pending);

        Instant before = Instant.now();

        RecoveryOutcome outcome = worker.process(id);

        Instant after = Instant.now();

        PaymentEntity persisted = reload(id);

        assertEquals(RecoveryOutcome.UNRESOLVED, outcome);
        assertEquals(PaymentStatus.UNKNOWN, persisted.getStatus());

        assertEquals(1, persisted.getRecoveryAttempts());

        assertNotNull(persisted.getNextRetryAt());

        assertFalse(
                persisted.getNextRetryAt()
                        .isBefore(before.plusSeconds(30))
        );

        assertFalse(
                persisted.getNextRetryAt()
                        .isAfter(after.plusSeconds(30))
        );

        assertNull(persisted.getProviderReference());

        // Claim must be released after completion.
        assertNull(storedClaimToken(id));

        verify(provider).getStatus(reference);
        verify(provider, never()).charge(any());
    }

    // =========================================================
    // TEST 2 — TRANSIENT FAILURE -> DEFERRED
    // =========================================================

    @Test
    void transientFailure_shouldPersistDeferredWithoutIncrementingAttempts() {

        Long id = createPayment(PaymentStatus.UNKNOWN);
        String reference = merchantRef(id);

        when(provider.getStatus(reference))
                .thenThrow(
                        new TransientProviderException(
                                "Provider temporarily unavailable"
                        )
                );

        Instant before = Instant.now();

        RecoveryOutcome outcome = worker.process(id);

        Instant after = Instant.now();

        PaymentEntity persisted = reload(id);

        assertEquals(RecoveryOutcome.DEFERRED, outcome);

        assertEquals(PaymentStatus.UNKNOWN, persisted.getStatus());

        // DEFERRED must not increment recovery attempts.
        assertEquals(0, persisted.getRecoveryAttempts());

        assertNotNull(persisted.getNextRetryAt());

        assertFalse(
                persisted.getNextRetryAt()
                        .isBefore(before.plusSeconds(60))
        );

        assertFalse(
                persisted.getNextRetryAt()
                        .isAfter(after.plusSeconds(60))
        );

        assertNull(persisted.getProviderReference());

        // Claim must be released.
        assertNull(storedClaimToken(id));

        // Retry/Circuit Breaker may change the number of
        // provider attempts. At least one call is expected.
        verify(provider, atLeastOnce()).getStatus(reference);

        verify(provider, never()).charge(any());
    }

    // =========================================================
    // TEST 3 — PROVIDER SUCCESS -> RESOLVED
    // =========================================================

    @Test
    void providerSuccess_shouldPersistResolvedPayment() {

        Long id = createPayment(PaymentStatus.UNKNOWN);
        String reference = merchantRef(id);

        ProviderPaymentResult success = new ProviderPaymentResult(
                "PROVIDER-SUCCESS-001",
                ProviderPaymentStatus.SUCCESS
        );

        when(provider.getStatus(reference))
                .thenReturn(success);

        RecoveryOutcome outcome = worker.process(id);

        PaymentEntity persisted = reload(id);

        assertEquals(RecoveryOutcome.RESOLVED, outcome);

        assertEquals(PaymentStatus.SUCCESS, persisted.getStatus());

        assertEquals(
                success.providerReference(),
                persisted.getProviderReference()
        );

        assertEquals(0, persisted.getRecoveryAttempts());
        assertNull(persisted.getNextRetryAt());

        // Terminal completion must release the claim.
        assertNull(storedClaimToken(id));

        verify(provider).getStatus(reference);
        verify(provider, never()).charge(any());
    }

    // =========================================================
    // TEST 4 — PROVIDER FAILED -> RESOLVED
    // =========================================================

    @Test
    void providerFailed_shouldPersistResolvedFailure() {

        Long id = createPayment(PaymentStatus.UNKNOWN);
        String reference = merchantRef(id);

        ProviderPaymentResult failed = new ProviderPaymentResult(
                "PROVIDER-FAILED-001",
                ProviderPaymentStatus.FAILED
        );

        when(provider.getStatus(reference))
                .thenReturn(failed);

        RecoveryOutcome outcome = worker.process(id);

        PaymentEntity persisted = reload(id);

        assertEquals(RecoveryOutcome.RESOLVED, outcome);

        assertEquals(PaymentStatus.FAILED, persisted.getStatus());

        assertEquals(
                failed.providerReference(),
                persisted.getProviderReference()
        );

        assertEquals(0, persisted.getRecoveryAttempts());
        assertNull(persisted.getNextRetryAt());

        // Terminal completion must release the claim.
        assertNull(storedClaimToken(id));

        verify(provider).getStatus(reference);
        verify(provider, never()).charge(any());
    }

    // =========================================================
    // TEST 5 — TWO PENDING RESPONSES -> TWO ATTEMPTS
    // =========================================================

    @Test
    void twoPendingResponses_shouldPersistTwoRecoveryAttempts() {

        Long id = createPayment(PaymentStatus.UNKNOWN);
        String reference = merchantRef(id);

        ProviderPaymentResult pending = new ProviderPaymentResult(
                "PROVIDER-PENDING-002",
                ProviderPaymentStatus.PENDING
        );

        when(provider.getStatus(reference))
                .thenReturn(pending);

        // FIRST RECOVERY

        RecoveryOutcome firstOutcome = worker.process(id);

        assertEquals(
                RecoveryOutcome.UNRESOLVED,
                firstOutcome
        );

        PaymentEntity first = reload(id);

        assertEquals(1, first.getRecoveryAttempts());

        Instant firstDeadline = first.getNextRetryAt();

        assertNotNull(firstDeadline);
        assertNull(storedClaimToken(id));

        // Simulate time passing until the retry becomes due.
        makeRetryDue(id);

        // SECOND RECOVERY

        RecoveryOutcome secondOutcome = worker.process(id);

        assertEquals(
                RecoveryOutcome.UNRESOLVED,
                secondOutcome
        );

        PaymentEntity second = reload(id);

        assertEquals(PaymentStatus.UNKNOWN, second.getStatus());

        assertEquals(2, second.getRecoveryAttempts());

        assertNotNull(second.getNextRetryAt());

        assertFalse(
                second.getNextRetryAt()
                        .isBefore(firstDeadline)
        );

        // The second claim must also be released.
        assertNull(storedClaimToken(id));

        verify(provider, times(2)).getStatus(reference);
        verify(provider, never()).charge(any());
    }

    // =========================================================
    // TEST 6 — ALREADY SUCCESSFUL -> SKIPPED
    // =========================================================

    @Test
    void alreadySuccessfulPayment_shouldBeSkipped() {

        Long id = createPayment(PaymentStatus.SUCCESS);

        PaymentEntity before = reload(id);

        Long originalVersion = before.getVersion();

        String originalProviderReference =
                before.getProviderReference();

        RecoveryOutcome outcome = worker.process(id);

        PaymentEntity after = reload(id);

        assertEquals(RecoveryOutcome.SKIPPED, outcome);

        assertEquals(PaymentStatus.SUCCESS, after.getStatus());

        assertEquals(originalVersion, after.getVersion());

        assertEquals(
                originalProviderReference,
                after.getProviderReference()
        );

        assertEquals(0, after.getRecoveryAttempts());

        assertNull(after.getNextRetryAt());
        assertNull(storedClaimToken(id));

        // No provider call because claim was rejected.
        verifyNoInteractions(provider);
    }


    @Test
    void scheduler_shouldRecoverEligiblePaymentAndSkipNotDuePayment() {
        // Arrange: Payment A đã quá grace period.
        Long eligibleId = createPayment(PaymentStatus.UNKNOWN);
        String eligibleRef = merchantRef(eligibleId);

        // Payment B vừa chuyển UNKNOWN, chưa đủ điều kiện.
        Long notDueId = createPayment(PaymentStatus.UNKNOWN);
        String notDueRef = merchantRef(notDueId);

        jdbcTemplate.update(
                """
                UPDATE payments
                SET updated_at = clock_timestamp()
                WHERE id = ?
                """,
                notDueId
        );

        ProviderPaymentResult success = new ProviderPaymentResult(
                "PROVIDER-SCHEDULER-" + UUID.randomUUID(),
                ProviderPaymentStatus.SUCCESS
        );

        when(provider.getStatus(eligibleRef))
                .thenReturn(success);

        // Act: Kích hoạt một lượt Scheduler thủ công.
        scheduler.recoverPayments();

        // Assert: Payment A đã được recovery thành công.
        PaymentEntity eligible = reload(eligibleId);

        assertEquals(PaymentStatus.SUCCESS, eligible.getStatus());
        assertEquals(
                success.providerReference(),
                eligible.getProviderReference()
        );
        assertNull(storedClaimToken(eligibleId));

        // Payment B chưa đủ điều kiện nên giữ nguyên.
        PaymentEntity notDue = reload(notDueId);

        assertEquals(PaymentStatus.UNKNOWN, notDue.getStatus());
        assertEquals(0, notDue.getRecoveryAttempts());
        assertNull(storedClaimToken(notDueId));

        verify(provider).getStatus(eligibleRef);
        verify(provider, never()).getStatus(notDueRef);
    }

}
