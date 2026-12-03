
package com.bankflow.payment.repository;

import com.bankflow.payment.domain.PaymentStatus;
import com.bankflow.payment.entity.PaymentEntity;
import com.bankflow.payment.provider.ProviderPaymentResult;
import com.bankflow.payment.provider.ProviderPaymentStatus;
import com.bankflow.payment.recovery.RecoveryClaim;
import com.bankflow.payment.service.PaymentRecoveryTerminalService;
import com.bankflow.transfer.enums.Currency;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PaymentRecoveryClaimIntegrationTest {

    private static final Instant NOW =
            Instant.parse("2026-12-02T10:00:00Z");

    private static final Instant CUTOFF =
            NOW.minusSeconds(300);

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private PaymentRecoveryClaimRepository claimRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PaymentRecoveryTerminalService terminalService;

    private final List<Long> createdIds = new ArrayList<>();

    private Long createPayment(
            PaymentStatus status,
            Instant updatedAt,
            Instant nextRetryAt
    ) {
        PaymentEntity payment = PaymentEntity.createPending(
                new BigDecimal("100000.00"),
                Currency.VND,
                "PAY-CLAIM-IT-" + UUID.randomUUID()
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
                // Initial status.
            }
        }

        Long id = paymentRepository.saveAndFlush(payment).getId();
        createdIds.add(id);

        jdbcTemplate.update(
                """
                UPDATE payments
                SET updated_at = ?,
                    next_retry_at = ?
                WHERE id = ?
                """,
                utc(updatedAt),
                nextRetryAt == null ? null : utc(nextRetryAt),
                id
        );

        return id;
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(
                instant, ZoneOffset.UTC
        );
    }

    private Optional<RecoveryClaim> claim(
            Long paymentId,
            UUID token,
            Instant now
    ) {
        return claimRepository.tryClaim(
                paymentId,
                token,
                now,
                now.minusSeconds(300),
                now.plusSeconds(60)
        );
    }

    private Long createEligibleUnknown() {
        return createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(600),
                null
        );
    }

    @AfterEach
    void cleanup() {
        try {
            paymentRepository.deleteAllById(createdIds);
            paymentRepository.flush();
        } finally {
            createdIds.clear();
        }
    }

    @Test
    void eligibleUnknown_shouldClaimSuccessfully() {
        Long id = createEligibleUnknown();
        UUID token = UUID.randomUUID();

        RecoveryClaim result =
                claim(id, token, NOW).orElseThrow();

        assertEquals(id, result.paymentId());
        assertEquals(token, result.token());
        assertEquals(NOW.plusSeconds(60), result.leaseUntil());

        UUID storedToken = jdbcTemplate.queryForObject(
                """
                SELECT recovery_claim_token
                FROM payments WHERE id = ?
                """,
                UUID.class,
                id
        );

        assertEquals(token, storedToken);
    }

    @Test
    void secondClaimBeforeLeaseExpiry_shouldFail() {
        Long id = createEligibleUnknown();

        UUID tokenA = UUID.randomUUID();
        UUID tokenB = UUID.randomUUID();

        assertTrue(claim(id, tokenA, NOW).isPresent());

        Optional<RecoveryClaim> second =
                claim(id, tokenB, NOW.plusSeconds(10));

        assertTrue(second.isEmpty());

        UUID storedToken = jdbcTemplate.queryForObject(
                "SELECT recovery_claim_token FROM payments WHERE id = ?",
                UUID.class,
                id
        );

        assertEquals(tokenA, storedToken);
    }

    @Test
    void terminalPayment_shouldNotBeClaimed() {
        Long successId = createPayment(
                PaymentStatus.SUCCESS,
                NOW.minusSeconds(600),
                null
        );

        Long failedId = createPayment(
                PaymentStatus.FAILED,
                NOW.minusSeconds(600),
                null
        );

        assertTrue(
                claim(successId, UUID.randomUUID(), NOW).isEmpty()
        );

        assertTrue(
                claim(failedId, UUID.randomUUID(), NOW).isEmpty()
        );
    }

    @Test
    void futureRetry_shouldNotBeClaimed() {
        Long id = createPayment(
                PaymentStatus.UNKNOWN,
                NOW.minusSeconds(600),
                NOW.plusSeconds(120)
        );

        assertTrue(
                claim(id, UUID.randomUUID(), NOW).isEmpty()
        );
    }

    @Test
    void expiredLease_shouldAllowNewClaim() {
        Long id = createEligibleUnknown();

        UUID tokenA = UUID.randomUUID();
        UUID tokenB = UUID.randomUUID();

        RecoveryClaim first =
                claim(id, tokenA, NOW).orElseThrow();

        Instant afterExpiry = NOW.plusSeconds(61);

        RecoveryClaim second =
                claim(id, tokenB, afterExpiry).orElseThrow();

        assertNotEquals(first.token(), second.token());
        assertEquals(tokenB, second.token());
        assertEquals(
                afterExpiry.plusSeconds(60),
                second.leaseUntil()
        );
    }

    @Test
    void successfulClaim_shouldIncrementVersionOnce() {
        Long id = createEligibleUnknown();

        Long before = paymentRepository
                .findById(id)
                .orElseThrow()
                .getVersion();

        assertTrue(
                claim(id, UUID.randomUUID(), NOW).isPresent()
        );

        Long after = paymentRepository
                .findById(id)
                .orElseThrow()
                .getVersion();

        assertEquals(before + 1, after);
    }

    @Test
    void twoConcurrentWorkers_onlyOneShouldClaim()
            throws Exception {

        Long id = createEligibleUnknown();

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Callable<Optional<RecoveryClaim>> task = () -> {
                ready.countDown();
                start.await();

                return claim(
                        id,
                        UUID.randomUUID(),
                        NOW
                );
            };

            Future<Optional<RecoveryClaim>> futureA =
                    executor.submit(task);

            Future<Optional<RecoveryClaim>> futureB =
                    executor.submit(task);

            assertTrue(ready.await(5, TimeUnit.SECONDS));

            start.countDown();

            Optional<RecoveryClaim> resultA =
                    futureA.get(10, TimeUnit.SECONDS);

            Optional<RecoveryClaim> resultB =
                    futureB.get(10, TimeUnit.SECONDS);

            long successCount = List.of(resultA, resultB)
                    .stream()
                    .filter(Optional::isPresent)
                    .count();

            assertEquals(1, successCount);

        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    private RecoveryClaim claimWithActiveLease(Long paymentId) {
        Instant now = Instant.now();

        return claimRepository.tryClaim(
                paymentId,
                UUID.randomUUID(),
                now,
                now.minusSeconds(300),
                now.plusSeconds(300)
        ).orElseThrow();
    }

    @Test
    void validClaim_shouldCompleteUnresolvedAndReleaseClaim() {
        Long id = createEligibleUnknown();

        RecoveryClaim claim = claimWithActiveLease(id);

        Long versionBefore = paymentRepository.findById(id)
                .orElseThrow()
                .getVersion();

        Instant nextRetryAt = Instant.now()
                .truncatedTo(ChronoUnit.MICROS)
                .plusSeconds(60);

        boolean completed = claimRepository.completeUnresolved(
                claim,
                nextRetryAt
        );

        assertTrue(completed);

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(PaymentStatus.UNKNOWN, payment.getStatus());
        assertEquals(1, payment.getRecoveryAttempts());
        assertEquals(nextRetryAt, payment.getNextRetryAt());
        assertEquals(versionBefore + 1, payment.getVersion());

        UUID storedToken = jdbcTemplate.queryForObject(
                "SELECT recovery_claim_token FROM payments WHERE id = ?",
                UUID.class,
                id
        );

        OffsetDateTime storedLease = jdbcTemplate.queryForObject(
                "SELECT recovery_lease_until FROM payments WHERE id = ?",
                OffsetDateTime.class,
                id
        );

        assertNull(storedToken);
        assertNull(storedLease);
    }

    @Test
    void wrongToken_shouldNotUpdateRecoveryMetadata() {
        Long id = createEligibleUnknown();

        RecoveryClaim actualClaim = claimWithActiveLease(id);

        RecoveryClaim wrongClaim = new RecoveryClaim(
                id,
                UUID.randomUUID(),
                actualClaim.leaseUntil()
        );

        boolean completed = claimRepository.completeUnresolved(
                wrongClaim,
                Instant.now().plusSeconds(60)
        );

        assertFalse(completed);

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(0, payment.getRecoveryAttempts());
        assertNull(payment.getNextRetryAt());

        UUID storedToken = jdbcTemplate.queryForObject(
                "SELECT recovery_claim_token FROM payments WHERE id = ?",
                UUID.class,
                id
        );

        assertEquals(actualClaim.token(), storedToken);
    }

    @Test
    void expiredLease_shouldRejectCompletion() {
        Long id = createEligibleUnknown();

        RecoveryClaim claim = claimWithActiveLease(id);

        jdbcTemplate.update(
                """
                UPDATE payments
                SET recovery_lease_until =
                        clock_timestamp() - INTERVAL '1 second'
                WHERE id = ?
                """,
                id
        );

        boolean completed = claimRepository.completeUnresolved(
                claim,
                Instant.now().plusSeconds(60)
        );

        assertFalse(completed);

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(0, payment.getRecoveryAttempts());
        assertNull(payment.getNextRetryAt());
    }

    @Test
    void staleWorker_shouldNotOverwriteNewClaim() {
        Long id = createEligibleUnknown();

        RecoveryClaim claimA = claimWithActiveLease(id);

        jdbcTemplate.update(
                """
                UPDATE payments
                SET recovery_lease_until =
                        clock_timestamp() - INTERVAL '1 second'
                WHERE id = ?
                """,
                id
        );

        RecoveryClaim claimB = claimWithActiveLease(id);

        assertNotEquals(claimA.token(), claimB.token());

        boolean staleCompletion =
                claimRepository.completeUnresolved(
                        claimA,
                        Instant.now().plusSeconds(30)
                );

        assertFalse(staleCompletion);

        UUID storedToken = jdbcTemplate.queryForObject(
                "SELECT recovery_claim_token FROM payments WHERE id = ?",
                UUID.class,
                id
        );

        assertEquals(claimB.token(), storedToken);

        Instant nextRetryAt = Instant.now().plusSeconds(60);

        boolean currentCompletion =
                claimRepository.completeUnresolved(
                        claimB,
                        nextRetryAt
                );

        assertTrue(currentCompletion);

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(1, payment.getRecoveryAttempts());
        assertEquals(nextRetryAt, payment.getNextRetryAt());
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

    private OffsetDateTime storedLease(Long paymentId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT recovery_lease_until
                FROM payments
                WHERE id = ?
                """,
                OffsetDateTime.class,
                paymentId
        );
    }


    @Test
    void validClaim_providerSuccess_shouldCommitAndReleaseClaim() {
        Long id = createEligibleUnknown();
        RecoveryClaim claim = claimWithActiveLease(id);

        Long versionBefore = paymentRepository.findById(id)
                .orElseThrow()
                .getVersion();

        ProviderPaymentResult result = new ProviderPaymentResult(
                "PROVIDER-SUCCESS-" + UUID.randomUUID(),
                ProviderPaymentStatus.SUCCESS
        );

        boolean completed = terminalService.completeTerminal(
                claim,
                result
        );

        assertTrue(completed);

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(PaymentStatus.SUCCESS, payment.getStatus());
        assertEquals(result.providerReference(),
                payment.getProviderReference());

        assertEquals(versionBefore + 2, payment.getVersion());

        assertNull(storedClaimToken(id));
        assertNull(storedLease(id));
    }


    @Test
    void validClaim_providerFailed_shouldCommitAndReleaseClaim() {
        Long id = createEligibleUnknown();
        RecoveryClaim claim = claimWithActiveLease(id);

        ProviderPaymentResult result = new ProviderPaymentResult(
                "PROVIDER-FAILED-" + UUID.randomUUID(),
                ProviderPaymentStatus.FAILED
        );

        boolean completed = terminalService.completeTerminal(
                claim,
                result
        );

        assertTrue(completed);

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(PaymentStatus.FAILED, payment.getStatus());
        assertEquals(result.providerReference(),
                payment.getProviderReference());

        assertNull(storedClaimToken(id));
        assertNull(storedLease(id));
    }


    @Test
    void wrongToken_shouldNotCompleteTerminal() {
        Long id = createEligibleUnknown();

        RecoveryClaim realClaim = claimWithActiveLease(id);

        RecoveryClaim wrongClaim = new RecoveryClaim(
                id,
                UUID.randomUUID(),
                realClaim.leaseUntil()
        );

        ProviderPaymentResult result = new ProviderPaymentResult(
                "PROVIDER-" + UUID.randomUUID(),
                ProviderPaymentStatus.SUCCESS
        );

        boolean completed = terminalService.completeTerminal(
                wrongClaim,
                result
        );

        assertFalse(completed);

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(PaymentStatus.UNKNOWN, payment.getStatus());
        assertNull(payment.getProviderReference());

        assertEquals(realClaim.token(), storedClaimToken(id));
    }


    @Test
    void expiredLease_shouldNotCompleteTerminal() {
        Long id = createEligibleUnknown();
        RecoveryClaim claim = claimWithActiveLease(id);

        jdbcTemplate.update(
                """
                UPDATE payments
                SET recovery_lease_until =
                    clock_timestamp() - INTERVAL '1 second'
                WHERE id = ?
                """,
                id
        );

        ProviderPaymentResult result = new ProviderPaymentResult(
                "PROVIDER-" + UUID.randomUUID(),
                ProviderPaymentStatus.SUCCESS
        );

        boolean completed = terminalService.completeTerminal(
                claim,
                result
        );

        assertFalse(completed);

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(PaymentStatus.UNKNOWN, payment.getStatus());
        assertNull(payment.getProviderReference());
        assertEquals(claim.token(), storedClaimToken(id));
    }


    @Test
    void staleWorker_shouldNotCommitTerminalResult() {
        Long id = createEligibleUnknown();

        RecoveryClaim claimA = claimWithActiveLease(id);

        jdbcTemplate.update(
                """
                UPDATE payments
                SET recovery_lease_until =
                    clock_timestamp() - INTERVAL '1 second'
                WHERE id = ?
                """,
                id
        );

        RecoveryClaim claimB = claimWithActiveLease(id);

        assertNotEquals(claimA.token(), claimB.token());

        ProviderPaymentResult staleResult = new ProviderPaymentResult(
                "PROVIDER-STALE-" + UUID.randomUUID(),
                ProviderPaymentStatus.SUCCESS
        );

        assertFalse(terminalService.completeTerminal(
                claimA,
                staleResult
        ));

        assertEquals(claimB.token(), storedClaimToken(id));

        PaymentEntity before = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(PaymentStatus.UNKNOWN, before.getStatus());
        assertNull(before.getProviderReference());

        ProviderPaymentResult currentResult = new ProviderPaymentResult(
                "PROVIDER-CURRENT-" + UUID.randomUUID(),
                ProviderPaymentStatus.FAILED
        );

        assertTrue(terminalService.completeTerminal(
                claimB,
                currentResult
        ));

        PaymentEntity after = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(PaymentStatus.FAILED, after.getStatus());
        assertEquals(currentResult.providerReference(),
                after.getProviderReference());

        assertNull(storedClaimToken(id));
        assertNull(storedLease(id));
    }


    @Test
    void invalidProviderReference_shouldRollbackAndKeepClaim() {
        Long id = createEligibleUnknown();

        RecoveryClaim claim = claimWithActiveLease(id);

        Long versionBefore = paymentRepository.findById(id)
                .orElseThrow()
                .getVersion();

        ProviderPaymentResult invalidResult =
                new ProviderPaymentResult(
                        " ",
                        ProviderPaymentStatus.SUCCESS
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> terminalService.completeTerminal(
                        claim,
                        invalidResult
                )
        );

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(PaymentStatus.UNKNOWN, payment.getStatus());
        assertNull(payment.getProviderReference());
        assertEquals(versionBefore, payment.getVersion());

        assertEquals(claim.token(), storedClaimToken(id));
        assertNotNull(storedLease(id));
    }


    @Test
    void validClaim_shouldCompleteDeferredWithoutIncrementingAttempts() {
        Long id = createEligibleUnknown();
        RecoveryClaim claim = claimWithActiveLease(id);

        Long versionBefore = paymentRepository.findById(id)
                .orElseThrow()
                .getVersion();

        Instant nextRetryAt = Instant.now()
                .truncatedTo(ChronoUnit.MICROS)
                .plusSeconds(60);

        boolean completed = claimRepository.completeDeferred(
                claim,
                nextRetryAt
        );

        assertTrue(completed);

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(PaymentStatus.UNKNOWN, payment.getStatus());
        assertEquals(0, payment.getRecoveryAttempts());
        assertEquals(nextRetryAt, payment.getNextRetryAt());
        assertEquals(versionBefore + 1, payment.getVersion());

        assertNull(storedClaimToken(id));
        assertNull(storedLease(id));
    }


    @Test
    void wrongToken_shouldNotCompleteDeferred() {
        Long id = createEligibleUnknown();

        RecoveryClaim realClaim = claimWithActiveLease(id);

        RecoveryClaim wrongClaim = new RecoveryClaim(
                id,
                UUID.randomUUID(),
                realClaim.leaseUntil()
        );

        boolean completed = claimRepository.completeDeferred(
                wrongClaim,
                Instant.now().plusSeconds(60)
        );

        assertFalse(completed);

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(0, payment.getRecoveryAttempts());
        assertNull(payment.getNextRetryAt());
        assertEquals(realClaim.token(), storedClaimToken(id));
    }


    @Test
    void staleWorker_shouldNotCompleteDeferred() {
        Long id = createEligibleUnknown();

        RecoveryClaim claimA = claimWithActiveLease(id);

        jdbcTemplate.update(
                """
                UPDATE payments
                SET recovery_lease_until =
                    clock_timestamp() - INTERVAL '1 second'
                WHERE id = ?
                """,
                id
        );

        RecoveryClaim claimB = claimWithActiveLease(id);

        assertNotEquals(claimA.token(), claimB.token());

        Instant nextRetryAt = Instant.now()
                .truncatedTo(ChronoUnit.MICROS)
                .plusSeconds(60);

        assertFalse(claimRepository.completeDeferred(
                claimA,
                nextRetryAt
        ));

        assertEquals(claimB.token(), storedClaimToken(id));

        assertTrue(claimRepository.completeDeferred(
                claimB,
                nextRetryAt
        ));

        PaymentEntity payment = paymentRepository.findById(id)
                .orElseThrow();

        assertEquals(0, payment.getRecoveryAttempts());
        assertEquals(nextRetryAt, payment.getNextRetryAt());

        assertNull(storedClaimToken(id));
        assertNull(storedLease(id));
    }


}
