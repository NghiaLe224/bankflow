package com.bankflow.risk.service;

import com.bankflow.risk.model.RiskAssessment;
import com.bankflow.risk.model.RiskRule;
import com.bankflow.risk.model.TransferRiskContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RiskAssessmentServiceTest {

    private final RiskAssessmentService service =
            new RiskAssessmentService();

    @ParameterizedTest
    @CsvSource({
            "10000000, 200000000, VND, false, false",
            "99999999, 200000000, VND, false, false",
            "100000000, 200000000, VND, true, false",
            "45000000, 50000000, VND, false, true",
            "190000000, 200000000, VND, true, true",
            "899, 1000, VND, false, false",
            "900, 1000, VND, false, true",
            "1000, 1000, VND, false, true",
            "9999.99, 20000, USD, false, false",
            "10000, 20000, USD, true, false"
    })
    void shouldEvaluateRiskRules(
            String amount,
            String balance,
            String currency,
            boolean expectedHighValue,
            boolean expectedHighUtilization
    ) {

        TransferRiskContext context = new TransferRiskContext(
                new BigDecimal(amount),
                currency,
                new BigDecimal(balance)
        );

        RiskAssessment result = service.assess(context);

        assertEquals(
                expectedHighValue,
                result.triggeredRules().contains(
                        RiskRule.HIGH_VALUE_TRANSFER
                )
        );

        assertEquals(
                expectedHighUtilization,
                result.triggeredRules().contains(
                        RiskRule.HIGH_BALANCE_UTILIZATION
                )
        );

        assertEquals(
                expectedHighValue || expectedHighUtilization,
                result.isSuspicious()
        );

        int expectedRuleCount =
                (expectedHighValue ? 1 : 0)
                        + (expectedHighUtilization ? 1 : 0);

        assertEquals(
                expectedRuleCount,
                result.triggeredRules().size()
        );
    }

    @Test
    void shouldRejectMissingCurrencyThreshold() {

        TransferRiskContext context = new TransferRiskContext(
                new BigDecimal("100"),
                "UNKNOWN",
                new BigDecimal("1000")
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.assess(context)
        );
    }

    @Test
    void shouldRejectNullContext() {

        assertThrows(
                NullPointerException.class,
                () -> service.assess(null)
        );
    }

    @ParameterizedTest
    @CsvSource({
            "0, 100",
            "-1, 100",
            "100, 0",
            "100, -1",
            "101, 100"
    })
    void shouldRejectInvalidRiskContext(
            String amount,
            String balance
    ) {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TransferRiskContext(
                        new BigDecimal(amount),
                        "VND",
                        new BigDecimal(balance)
                )
        );
    }

    @Test
    void shouldProtectAssessmentFromOriginalListMutation() {

        List<RiskRule> rules = new ArrayList<>();

        rules.add(RiskRule.HIGH_VALUE_TRANSFER);

        RiskAssessment assessment =
                new RiskAssessment(rules);

        rules.clear();

        assertTrue(assessment.isSuspicious());

        assertEquals(
                List.of(RiskRule.HIGH_VALUE_TRANSFER),
                assessment.triggeredRules()
        );
    }

    @Test
    void shouldPreventModificationThroughAccessor() {

        RiskAssessment assessment = new RiskAssessment(
                List.of(RiskRule.HIGH_VALUE_TRANSFER)
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> assessment.triggeredRules().clear()
        );
    }
}