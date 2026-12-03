package com.bankflow.payment.recovery;

import com.bankflow.payment.domain.PaymentStatus;
import com.bankflow.payment.repository.PaymentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.*;


@Component
public class PaymentRecoveryScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(PaymentRecoveryScheduler.class);

    private static final int BATCH_SIZE = 100;
    private static final Duration GRACE_PERIOD = Duration.ofMinutes(5);

    private final PaymentRecoveryWorker worker;
    private final PaymentRepository paymentRepository;
    private final Clock clock;

    public PaymentRecoveryScheduler(PaymentRecoveryWorker worker, PaymentRepository paymentRepository, Clock clock) {
        this.worker = worker;
        this.paymentRepository = paymentRepository;
        this.clock = clock;
    }

    @Scheduled(cron = "${bankflow.recover.cron:-}")
    public void recoverPayments() {
        Instant now = clock.instant();
        OffsetDateTime cutoff = OffsetDateTime.ofInstant(
                now.minus(GRACE_PERIOD),
                ZoneOffset.UTC
        );

        var payments = paymentRepository.findEligibleRecoveryBatch(
                PaymentStatus.UNKNOWN,
                cutoff,
                now,
                PageRequest.of(0, BATCH_SIZE)
        );

        for (var payment : payments) {
            try {
                worker.process(payment.getId());
            } catch (RuntimeException e) {
                log.error("Recovery failed for paymentId={}", payment.getId(), e);
            }
        }
    }
}
