package com.bankflow.audit.service;

import com.bankflow.audit.model.AuditActorType;
import com.bankflow.audit.model.AuditAggregateType;
import com.bankflow.audit.model.AuditEventType;
import com.bankflow.audit.model.AuditRecordDraft;
import com.bankflow.audit.repository.AuditRepository;
import com.bankflow.risk.model.RiskAssessment;
import com.bankflow.risk.model.RiskRule;
import com.bankflow.risk.model.TransferRiskContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;

@Service
public class AuditService {

    private final AuditRepository auditRepository;
    private final ObjectMapper objectMapper;

    public AuditService(
            AuditRepository auditRepository,
            ObjectMapper objectMapper
    ) {
        this.auditRepository = Objects.requireNonNull(auditRepository);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordTransferCompleted(
            Long userId,
            Long transferId,
            Long fromAccountId,
            Long toAccountId,
            BigDecimal amount,
            String currency
    ) {

        if (fromAccountId == null || fromAccountId <= 0) {
            throw new IllegalArgumentException(
                    "From account ID must be positive"
            );
        }

        if (toAccountId == null || toAccountId <= 0) {
            throw new IllegalArgumentException(
                    "To account ID must be positive"
            );
        }

        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException(
                    "Amount must be positive"
            );
        }

        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException(
                    "Currency must not be null or blank"
            );
        }

        Map<String, Object> metadata = Map.of(
                "fromAccountId", fromAccountId,
                "toAccountId", toAccountId,
                "amount", amount,
                "currency", currency
        );

        String metadataJson =
                objectMapper.writeValueAsString(metadata);

        AuditRecordDraft audit = new AuditRecordDraft(
                AuditEventType.TRANSFER_COMPLETED,
                AuditAggregateType.TRANSFER,
                transferId,
                AuditActorType.USER,
                userId,
                metadataJson
        );

        auditRepository.insert(audit);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordTransferRiskFlagged(
            Long userId,
            Long transferId,
            TransferRiskContext context,
            RiskAssessment assessment
    ) {

        Objects.requireNonNull(
                context,
                "Transfer risk context must not be null"
        );

        Objects.requireNonNull(
                assessment,
                "Risk assessment must not be null"
        );

        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException(
                    "User ID must be positive"
            );
        }

        if (!assessment.isSuspicious()) {
            throw new IllegalArgumentException(
                    "Cannot record risk flag for a non-suspicious transfer"
            );
        }

        Map<String, Object> metadata = Map.of(
                "initiatedByUserId", userId,
                "amount", context.amount(),
                "currency", context.currency(),
                "balanceBeforeTransfer", context.balanceBeforeTransfer(),
                "triggeredRules", assessment.triggeredRules()
                        .stream()
                        .map(RiskRule::name)
                        .toList(),
                "suspicious", assessment.isSuspicious()
        );

        String metadataJson =
                objectMapper.writeValueAsString(metadata);

        AuditRecordDraft audit = new AuditRecordDraft(
                AuditEventType.TRANSFER_RISK_FLAGGED,
                AuditAggregateType.TRANSFER,
                transferId,
                AuditActorType.SYSTEM,
                null,
                metadataJson
        );

        auditRepository.insert(audit);
    }
}