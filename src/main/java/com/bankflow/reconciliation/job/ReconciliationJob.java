package com.bankflow.reconciliation.job;

import com.bankflow.reconciliation.model.ReconciliationFinding;
import com.bankflow.reconciliation.model.ReconciliationReport;
import com.bankflow.reconciliation.model.ReconciliationType;
import com.bankflow.reconciliation.service.LedgerReconciliationService;
import com.bankflow.reconciliation.service.PaymentConsistencyService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(
        prefix = "bankflow.reconciliation",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = false
)
public class ReconciliationJob {

    private static final Logger log =
            LoggerFactory.getLogger(ReconciliationJob.class);
    private static final int MAX_LOGGED_FINDINGS = 100;
    private final PaymentConsistencyService paymentService;
    private final LedgerReconciliationService ledgerService;
    private final int batchSize;
    private final Duration gracePeriod;

    public ReconciliationJob(
            PaymentConsistencyService paymentService,
            LedgerReconciliationService ledgerService,
            @Value("${bankflow.reconciliation.batch-size:100}")
            int batchSize,
            @Value("${bankflow.reconciliation.grace-period-seconds:300}")
            long gracePeriodSeconds
    ) {

        this.paymentService =
                Objects.requireNonNull(paymentService);
        this.ledgerService =
                Objects.requireNonNull(ledgerService);
        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be positive"
            );
        }
        if (gracePeriodSeconds < 0) {
            throw new IllegalArgumentException(
                    "Grace period must not be negative"
            );
        }
        this.batchSize = batchSize;
        this.gracePeriod =
                Duration.ofSeconds(gracePeriodSeconds);
    }

    @Scheduled(
            fixedDelayString =
                    "${bankflow.reconciliation.fixed-delay-ms:60000}",
            initialDelayString =
                    "${bankflow.reconciliation.initial-delay-ms:60000}"
    )
    public void run() {

        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Reconciliation job must run outside a transaction"
            );
        }

        if (Thread.currentThread().isInterrupted()) {
            return;
        }

        UUID runId = UUID.randomUUID();

        log.info(
                "Reconciliation job started: runId={}",
                runId
        );

        runReconciliation(
                runId,
                ReconciliationType.PAYMENT,
                () -> paymentService.reconcile(
                        batchSize,
                        gracePeriod
                )
        );

        if (Thread.currentThread().isInterrupted()) {
            log.warn("Reconciliation job interrupted: runId={}", runId);
            return;
        }

        runReconciliation(
                runId,
                ReconciliationType.LEDGER,
                () -> ledgerService.reconcile(batchSize)
        );

        log.info(
                "Reconciliation job finished: runId={}",
                runId
        );
    }

    private void runReconciliation(
            UUID runId,
            ReconciliationType type,
            Supplier<ReconciliationReport> operation
    ) {

        long startedAt = System.nanoTime();
        try {
            ReconciliationReport report =
                    operation.get();
            long durationMs =
                    elapsedMillis(startedAt);
            logReport(
                    runId,
                    report,
                    durationMs
            );
        } catch (RuntimeException e) {
            log.error(
                    "Reconciliation execution failed: "
                            + "runId={}, type={}, "
                            + "durationMs={}, errorType={}",
                    runId,
                    type,
                    elapsedMillis(startedAt),
                    e.getClass().getSimpleName()
            );
        }
    }

    private void logReport(
            UUID runId,
            ReconciliationReport report,
            long durationMs
    ) {

        log.info(
                "Reconciliation completed: "
                        + "runId={}, type={}, checked={}, "
                        + "matched={}, mismatched={}, "
                        + "unresolved={}, findings={}, durationMs={}",

                runId,
                report.reconciliationType(),
                report.checkedRecords(),
                report.matchedRecords(),
                report.mismatchedRecords(),
                report.unresolvedRecords(),
                report.findingCount(),
                durationMs
        );

        int loggedFindings = 0;

        for (ReconciliationFinding finding
                : report.findings()) {

            if (loggedFindings >= MAX_LOGGED_FINDINGS) {
                break;
            }

            log.warn(
                    "Reconciliation finding: "
                            + "runId={}, type={}, "
                            + "aggregateId={}, discrepancy={}, "
                            + "mismatch={}, description={}",

                    runId,
                    finding.reconciliationType(),
                    finding.aggregateId(),
                    finding.discrepancyType(),
                    finding.isMismatch(),
                    finding.description()
            );

            loggedFindings++;
        }

        if (report.findingCount() > loggedFindings) {

            log.warn(
                    "Reconciliation findings truncated: "
                            + "runId={}, type={}, omitted={}",

                    runId,
                    report.reconciliationType(),
                    report.findingCount() - loggedFindings
            );
        }
    }

    private long elapsedMillis(long startedAt) {

        return TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - startedAt
        );
    }
}