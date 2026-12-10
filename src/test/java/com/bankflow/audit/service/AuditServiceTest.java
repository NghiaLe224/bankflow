package com.bankflow.audit.service;

import com.bankflow.audit.model.AuditActorType;
import com.bankflow.audit.model.AuditAggregateType;
import com.bankflow.audit.model.AuditEventType;
import com.bankflow.audit.model.AuditRecordDraft;
import com.bankflow.audit.repository.AuditRepository;
import com.bankflow.risk.model.RiskAssessment;
import com.bankflow.risk.model.RiskRule;
import com.bankflow.risk.model.TransferRiskContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuditServiceTest {

    @Mock
    private AuditRepository auditRepository;

    private final ObjectMapper objectMapper =
            JsonMapper.builder().build();

    private AuditService auditService;

    @BeforeEach
    void setUp() {
        auditService = new AuditService(
                auditRepository,
                objectMapper
        );
    }

    @Test
    void shouldRecordTransferCompletedWithUserActor() {

        auditService.recordTransferCompleted(
                15L,
                1001L,
                101L,
                102L,
                new BigDecimal("10000000"),
                "VND"
        );

        ArgumentCaptor<AuditRecordDraft> captor =
                ArgumentCaptor.forClass(AuditRecordDraft.class);

        verify(auditRepository).insert(captor.capture());

        AuditRecordDraft audit = captor.getValue();

        assertEquals(
                AuditEventType.TRANSFER_COMPLETED,
                audit.eventType()
        );

        assertEquals(
                AuditAggregateType.TRANSFER,
                audit.aggregateType()
        );

        assertEquals(1001L, audit.aggregateId());
        assertEquals(AuditActorType.USER, audit.actorType());
        assertEquals(15L, audit.actorUserId());

        Map<?, ?> metadata = objectMapper.readValue(
                audit.metadata(),
                Map.class
        );

        assertEquals(
                101L,
                ((Number) metadata.get("fromAccountId")).longValue()
        );

        assertEquals(
                102L,
                ((Number) metadata.get("toAccountId")).longValue()
        );

        assertEquals(
                0,
                new BigDecimal(metadata.get("amount").toString())
                        .compareTo(new BigDecimal("10000000"))
        );

        assertEquals("VND", metadata.get("currency"));
    }

    @Test
    void shouldRecordRiskFlagWithSystemActor() {

        TransferRiskContext context = new TransferRiskContext(
                new BigDecimal("190000000"),
                "VND",
                new BigDecimal("200000000")
        );

        RiskAssessment assessment = new RiskAssessment(
                List.of(
                        RiskRule.HIGH_VALUE_TRANSFER,
                        RiskRule.HIGH_BALANCE_UTILIZATION
                )
        );

        auditService.recordTransferRiskFlagged(
                15L,
                1001L,
                context,
                assessment
        );

        ArgumentCaptor<AuditRecordDraft> captor =
                ArgumentCaptor.forClass(AuditRecordDraft.class);

        verify(auditRepository).insert(captor.capture());

        AuditRecordDraft audit = captor.getValue();

        assertEquals(
                AuditEventType.TRANSFER_RISK_FLAGGED,
                audit.eventType()
        );

        assertEquals(
                AuditAggregateType.TRANSFER,
                audit.aggregateType()
        );

        assertEquals(1001L, audit.aggregateId());
        assertEquals(AuditActorType.SYSTEM, audit.actorType());
        assertNull(audit.actorUserId());

        Map<?, ?> metadata = objectMapper.readValue(
                audit.metadata(),
                Map.class
        );

        assertEquals(
                15L,
                ((Number) metadata.get("initiatedByUserId")).longValue()
        );

        assertEquals("VND", metadata.get("currency"));

        assertEquals(
                190000000L,
                ((Number) metadata.get("amount")).longValue()
        );

        assertEquals(
                200000000L,
                ((Number) metadata.get("balanceBeforeTransfer")).longValue()
        );

        assertEquals(true, metadata.get("suspicious"));

        assertEquals(
                List.of(
                        "HIGH_VALUE_TRANSFER",
                        "HIGH_BALANCE_UTILIZATION"
                ),
                metadata.get("triggeredRules")
        );
    }

    @Test
    void shouldRejectRiskFlagForNormalTransfer() {

        TransferRiskContext context = new TransferRiskContext(
                new BigDecimal("100"),
                "VND",
                new BigDecimal("1000")
        );

        RiskAssessment assessment =
                new RiskAssessment(List.of());

        assertThrows(
                IllegalArgumentException.class,
                () -> auditService.recordTransferRiskFlagged(
                        15L,
                        1001L,
                        context,
                        assessment
                )
        );

        verifyNoInteractions(auditRepository);
    }

    @Test
    void shouldPropagateRepositoryException() {

        IllegalStateException failure =
                new IllegalStateException("Audit insert failed");

        doThrow(failure)
                .when(auditRepository)
                .insert(any(AuditRecordDraft.class));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> auditService.recordTransferCompleted(
                        15L,
                        1001L,
                        101L,
                        102L,
                        new BigDecimal("10000000"),
                        "VND"
                )
        );

        assertSame(failure, exception);
    }
}