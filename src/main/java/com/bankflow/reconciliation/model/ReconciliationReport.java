package com.bankflow.reconciliation.model;

import java.util.List;
import java.util.Objects;

public record ReconciliationReport(
        ReconciliationType reconciliationType,
        long checkedRecords,
        List<ReconciliationFinding> findings
) {

    public ReconciliationReport {
        Objects.requireNonNull(
                reconciliationType,
                "Reconciliation type must not be null"
        );
        if (checkedRecords < 0) {
            throw new IllegalArgumentException(
                    "Checked records must not be negative"
            );
        }
        Objects.requireNonNull(
                findings,
                "Findings must not be null"
        );

        findings = List.copyOf(findings);

        for (ReconciliationFinding finding : findings) {

            if (finding.reconciliationType() != reconciliationType) {
                throw new IllegalArgumentException(
                        "Finding does not belong to reconciliation type"
                );
            }
        }

        long affectedRecords = findings.stream()
                .map(ReconciliationFinding::aggregateId)
                .distinct()
                .count();

        if (affectedRecords > checkedRecords) {
            throw new IllegalArgumentException(
                    "Affected records cannot exceed checked records"
            );
        }
    }

    public long mismatchedRecords() {

        return findings.stream()
                .filter(ReconciliationFinding::isMismatch)
                .map(ReconciliationFinding::aggregateId)
                .distinct()
                .count();
    }

    public long affectedRecords() {

        return findings.stream()
                .map(ReconciliationFinding::aggregateId)
                .distinct()
                .count();
    }

    public long unresolvedRecords() {

        return affectedRecords() - mismatchedRecords();
    }

    public long matchedRecords() {

        return checkedRecords - affectedRecords();
    }

    public int findingCount() {

        return findings.size();
    }

    public boolean hasFindings() {

        return !findings.isEmpty();
    }
}