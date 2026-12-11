package com.bankflow.reconciliation.service;

import com.bankflow.common.exception.CircuitBreakerOpenException;
import com.bankflow.common.exception.TransientProviderException;
import com.bankflow.payment.domain.PaymentStatus;
import com.bankflow.payment.provider.ProviderPaymentResult;
import com.bankflow.payment.provider.ProviderPaymentStatus;
import com.bankflow.payment.resilience.ResilientPaymentStatusClient;
import com.bankflow.reconciliation.model.DiscrepancyType;
import com.bankflow.reconciliation.model.PaymentSnapshot;
import com.bankflow.reconciliation.model.ReconciliationFinding;
import com.bankflow.reconciliation.model.ReconciliationReport;
import com.bankflow.reconciliation.model.ReconciliationType;
import com.bankflow.reconciliation.repository.PaymentReconciliationRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;

@Service
public class PaymentConsistencyService {

    private final PaymentReconciliationRepository repository;

    private final ResilientPaymentStatusClient statusClient;

    private final Clock clock;

    public PaymentConsistencyService(
            PaymentReconciliationRepository repository,
            ResilientPaymentStatusClient statusClient,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository);
        this.statusClient = Objects.requireNonNull(statusClient);
        this.clock = Objects.requireNonNull(clock);
    }

    public ReconciliationReport reconcile(
            int batchSize,
            Duration gracePeriod
    ) {

        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be positive"
            );
        }

        Objects.requireNonNull(
                gracePeriod,
                "Grace period must not be null"
        );

        if (gracePeriod.isNegative()) {
            throw new IllegalArgumentException(
                    "Grace period must not be negative"
            );
        }

        OffsetDateTime cutoff = OffsetDateTime.now(clock)
                .minus(gracePeriod);

        long highWaterMark = repository.findHighWaterMark();

        long lastId = 0;

        long checkedRecords = 0;

        List<ReconciliationFinding> findings =
                new ArrayList<>();

        while (lastId < highWaterMark) {

            List<PaymentSnapshot> batch =
                    repository.findBatch(
                            lastId,
                            highWaterMark,
                            cutoff,
                            batchSize
                    );

            if (batch.isEmpty()) {
                break;
            }

            for (PaymentSnapshot payment : batch) {

                inspectPayment(payment, findings);

                checkedRecords++;
            }

            lastId = batch.getLast().paymentId();
        }

        return new ReconciliationReport(
                ReconciliationType.PAYMENT,
                checkedRecords,
                findings
        );
    }

    private void inspectPayment(
            PaymentSnapshot payment,
            List<ReconciliationFinding> findings
    ) {

        if (payment.status() != PaymentStatus.SUCCESS
                && payment.status() != PaymentStatus.FAILED) {

            throw new IllegalStateException(
                    "Expected terminal payment: "
                            + payment.paymentId()
            );
        }

        boolean missingMerchantReference =
                isBlank(payment.merchantReference());

        boolean missingProviderReference =
                isBlank(payment.providerReference());

        if (missingMerchantReference) {

            addFinding(
                    findings,
                    payment,
                    DiscrepancyType.MISSING_MERCHANT_REFERENCE,
                    "Internal payment is missing merchant reference"
            );
        }

        if (missingProviderReference) {

            addFinding(
                    findings,
                    payment,
                    DiscrepancyType.MISSING_PROVIDER_REFERENCE,
                    "Terminal payment is missing provider reference"
            );
        }

        if (missingMerchantReference) {
            return;
        }

        ProviderPaymentResult result;

        try {

            result = statusClient.getStatus(
                    payment.merchantReference()
            );

        } catch (NoSuchElementException e) {

            addFinding(
                    findings,
                    payment,
                    DiscrepancyType.PROVIDER_RECORD_NOT_FOUND,
                    "Provider payment record was not found"
            );

            return;

        } catch (TransientProviderException
                 | CircuitBreakerOpenException e) {

            addFinding(
                    findings,
                    payment,
                    DiscrepancyType.PROVIDER_LOOKUP_FAILED,
                    "Provider lookup failed: "
                            + e.getClass().getSimpleName()
            );

            return;
        }

        if (!isValidProviderResult(result)) {

            addFinding(
                    findings,
                    payment,
                    DiscrepancyType.INVALID_PROVIDER_RESPONSE,
                    "Provider returned an invalid payment response"
            );

            return;
        }

        if (result.status() == ProviderPaymentStatus.PENDING) {

            addFinding(
                    findings,
                    payment,
                    DiscrepancyType.PROVIDER_STATUS_PENDING,
                    "Provider payment is still pending"
            );

        } else {

            PaymentStatus expectedStatus = switch (result.status()) {
                case SUCCESS -> PaymentStatus.SUCCESS;
                case FAILED -> PaymentStatus.FAILED;
                case PENDING -> PaymentStatus.PENDING;
            };

            if (payment.status() != expectedStatus) {

                addFinding(
                        findings,
                        payment,
                        DiscrepancyType.PAYMENT_STATUS_MISMATCH,
                        "Internal status: " + payment.status()
                                + ", provider status: "
                                + result.status()
                );
            }
        }

        if (!missingProviderReference
                && !payment.providerReference()
                .equals(result.providerReference())) {

            addFinding(
                    findings,
                    payment,
                    DiscrepancyType.PROVIDER_REFERENCE_MISMATCH,
                    "Internal and external provider references differ"
            );
        }
    }

    private boolean isValidProviderResult(
            ProviderPaymentResult result
    ) {

        return result != null
                && result.status() != null
                && !isBlank(result.providerReference())
                && result.providerReference().length() <= 100;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private void addFinding(
            List<ReconciliationFinding> findings,
            PaymentSnapshot payment,
            DiscrepancyType discrepancyType,
            String description
    ) {

        findings.add(
                new ReconciliationFinding(
                        discrepancyType,
                        payment.paymentId(),
                        description
                )
        );
    }
}
