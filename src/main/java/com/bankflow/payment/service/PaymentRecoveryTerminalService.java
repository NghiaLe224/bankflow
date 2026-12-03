
package com.bankflow.payment.service;

import com.bankflow.payment.entity.PaymentEntity;
import com.bankflow.payment.provider.ProviderPaymentResult;
import com.bankflow.payment.provider.ProviderPaymentStatus;
import com.bankflow.payment.recovery.RecoveryClaim;
import com.bankflow.payment.repository.PaymentRecoveryClaimRepository;
import com.bankflow.payment.repository.PaymentRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Service
public class PaymentRecoveryTerminalService {

    private final PaymentRecoveryClaimRepository claimRepository;
    private final PaymentRepository paymentRepository;

    @PersistenceContext
    private EntityManager entityManager;

    public PaymentRecoveryTerminalService(
            PaymentRecoveryClaimRepository claimRepository,
            PaymentRepository paymentRepository
    ) {
        this.claimRepository =
                Objects.requireNonNull(claimRepository);

        this.paymentRepository =
                Objects.requireNonNull(paymentRepository);
    }

    @Transactional
    public boolean completeTerminal(
            RecoveryClaim claim,
            ProviderPaymentResult result
    ) {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(result, "result");

        if (result.status() != ProviderPaymentStatus.SUCCESS
                && result.status() != ProviderPaymentStatus.FAILED) {
            throw new IllegalArgumentException(
                    "Terminal result must be SUCCESS or FAILED"
            );
        }

        if (!claimRepository.lockIfOwned(claim)) {
            return false;
        }

        PaymentEntity payment = paymentRepository
                .findById(claim.paymentId())
                .orElseThrow();

        payment.applyProviderResult(result);

        entityManager.flush();

        boolean released = claimRepository.releaseTerminalClaim(claim);

        if(!released) {
            throw new IllegalStateException(
                    "Terminal claim release failed; rolling back"
            );
        }

        return true;
    }
}
