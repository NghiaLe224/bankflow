
package com.bankflow.payment.service;

import com.bankflow.payment.recovery.RecoveryClaim;
import com.bankflow.payment.repository.PaymentRecoveryClaimRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class PaymentRecoveryClaimService {

    private static final Duration GRACE_PERIOD =
            Duration.ofMinutes(5);

    private static final Duration LEASE_DURATION =
            Duration.ofSeconds(60);

    private final PaymentRecoveryClaimRepository claimRepository;
    private final Clock clock;

    public PaymentRecoveryClaimService(
            PaymentRecoveryClaimRepository claimRepository
    ) {
        this.claimRepository =
                Objects.requireNonNull(claimRepository);
        this.clock = Clock.systemUTC();
    }

    @Transactional
    public Optional<RecoveryClaim> claim(Long paymentId) {
        Objects.requireNonNull(paymentId, "paymentId");

        Instant now = clock.instant();

        return claimRepository.tryClaim(
                paymentId,
                UUID.randomUUID(),
                now,
                now.minus(GRACE_PERIOD),
                now.plus(LEASE_DURATION)
        );
    }
}
