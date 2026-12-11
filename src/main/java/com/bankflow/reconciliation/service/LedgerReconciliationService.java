package com.bankflow.reconciliation.service;

import com.bankflow.reconciliation.model.DiscrepancyType;
import com.bankflow.reconciliation.model.LedgerSnapshot;
import com.bankflow.reconciliation.model.ReconciliationFinding;
import com.bankflow.reconciliation.model.ReconciliationReport;
import com.bankflow.reconciliation.model.ReconciliationType;
import com.bankflow.reconciliation.repository.LedgerReconciliationRepository;
import com.bankflow.transfer.enums.TransferStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Service
public class LedgerReconciliationService {

    private final LedgerReconciliationRepository repository;

    public LedgerReconciliationService(
            LedgerReconciliationRepository repository
    ) {
        this.repository = Objects.requireNonNull(repository);
    }

    public ReconciliationReport reconcile(int batchSize) {

        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be positive"
            );
        }

        long highWaterMark = repository.findHighWaterMark();

        long lastId = 0;

        long checkedRecords = 0;

        List<ReconciliationFinding> findings =
                new ArrayList<>();

        while (lastId < highWaterMark) {
            List<LedgerSnapshot> batch =
                    repository.findBatch(
                            lastId,
                            highWaterMark,
                            batchSize
                    );

            if (batch.isEmpty()) {
                break;
            }

            for (LedgerSnapshot snapshot : batch) {

                inspectLedger(snapshot, findings);

                checkedRecords++;
            }

            lastId = batch.getLast().transferId();
        }

        return new ReconciliationReport(
                ReconciliationType.LEDGER,
                checkedRecords,
                findings
        );
    }

    private void inspectLedger(
            LedgerSnapshot snapshot,
            List<ReconciliationFinding> findings
    ) {

        //Non-completed transfer
        if (snapshot.status() != TransferStatus.COMPLETED) {
            if (snapshot.entryCount() > 0) {
                addFinding(
                        findings,
                        snapshot,
                        DiscrepancyType
                                .UNEXPECTED_LEDGER_FOR_NON_COMPLETED_TRANSFER,
                        "Transfer status: " + snapshot.status()
                                + ", ledger entries: "
                                + snapshot.entryCount()
                );
            }

            return;
        }

        //Missing ledger entries
        if (snapshot.debitCount() == 0
                || snapshot.creditCount() == 0) {

            addFinding(
                    findings,
                    snapshot,
                    DiscrepancyType.MISSING_LEDGER_ENTRY,
                    "Expected one DEBIT and one CREDIT"
                            + ", actual DEBIT: "
                            + snapshot.debitCount()
                            + ", actual CREDIT: "
                            + snapshot.creditCount()
            );
        }

        //Unexpected ledger entries
        if (snapshot.entryCount() > 2
                || snapshot.debitCount() > 1
                || snapshot.creditCount() > 1) {

            addFinding(
                    findings,
                    snapshot,
                    DiscrepancyType.UNEXPECTED_LEDGER_ENTRY,
                    "Unexpected ledger entries"
                            + ", total: "
                            + snapshot.entryCount()
                            + ", DEBIT: "
                            + snapshot.debitCount()
                            + ", CREDIT: "
                            + snapshot.creditCount()
            );
        }

        //Amount mismatch
        if (hasAmountMismatch(snapshot)) {

            addFinding(
                    findings,
                    snapshot,
                    DiscrepancyType.LEDGER_AMOUNT_MISMATCH,
                    "Expected amount: "
                            + snapshot.transferAmount()
                            + ", entries with incorrect amount: "
                            + snapshot.amountMismatchCount()
            );
        }

        //Currency mismatch
        if (snapshot.currencyMismatchCount() > 0) {
            addFinding(
                    findings,
                    snapshot,
                    DiscrepancyType.LEDGER_CURRENCY_MISMATCH,
                    "Entries with incorrect currency: "
                            + snapshot.currencyMismatchCount()
            );
        }

        //Account mismatch
        if (snapshot.accountMismatchCount() > 0) {

            addFinding(
                    findings,
                    snapshot,
                    DiscrepancyType.LEDGER_ACCOUNT_MISMATCH,
                    "Entries with incorrect account: "
                            + snapshot.accountMismatchCount()
            );
        }
    }

    private boolean hasAmountMismatch(
            LedgerSnapshot snapshot
    ) {

        if (snapshot.amountMismatchCount() > 0) {
            return true;
        }

        boolean correctEntryCounts =
                snapshot.entryCount() == 2
                        && snapshot.debitCount() == 1
                        && snapshot.creditCount() == 1;

        if (!correctEntryCounts
                || snapshot.currencyMismatchCount() > 0) {

            return false;
        }

        return snapshot.debitTotal()
                .compareTo(snapshot.transferAmount()) != 0

                || snapshot.creditTotal()
                .compareTo(snapshot.transferAmount()) != 0;
    }

    private void addFinding(
            List<ReconciliationFinding> findings,
            LedgerSnapshot snapshot,
            DiscrepancyType discrepancyType,
            String description
    ) {

        findings.add(
                new ReconciliationFinding(
                        discrepancyType,
                        snapshot.transferId(),
                        description
                )
        );
    }
}
