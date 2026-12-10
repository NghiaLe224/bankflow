package com.bankflow.risk.service;

import com.bankflow.risk.model.RiskAssessment;
import com.bankflow.risk.model.RiskRule;
import com.bankflow.risk.model.TransferRiskContext;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class RiskAssessmentService {

    private static final Map<String, BigDecimal> HIGH_VALUE_THRESHOLDS =
            Map.of(
                    "VND", new BigDecimal("100000000"),
                    "USD", new BigDecimal("10000")
            );

    private static final BigDecimal HIGH_BALANCE_UTILIZATION_THRESHOLD =
            new BigDecimal("0.90");

    public RiskAssessment assess(TransferRiskContext context) {

        Objects.requireNonNull(
                context,
                "Transfer risk context must not be null"
        );

        List<RiskRule> triggeredRules = new ArrayList<>();

        if (isHighValueTransfer(context)) {
            triggeredRules.add(
                    RiskRule.HIGH_VALUE_TRANSFER
            );
        }

        if (isHighBalanceUtilization(context)) {
            triggeredRules.add(
                    RiskRule.HIGH_BALANCE_UTILIZATION
            );
        }

        return new RiskAssessment(triggeredRules);
    }

    private boolean isHighValueTransfer(
            TransferRiskContext context
    ) {

        BigDecimal threshold =
                HIGH_VALUE_THRESHOLDS.get(context.currency());

        if (threshold == null) {
            throw new IllegalStateException(
                    "Missing high-value threshold for currency: "
                            + context.currency()
            );
        }

        return context.amount().compareTo(threshold) >= 0;
    }

    private boolean isHighBalanceUtilization(
            TransferRiskContext context
    ) {

        BigDecimal threshold =
                context.balanceBeforeTransfer()
                        .multiply(
                                HIGH_BALANCE_UTILIZATION_THRESHOLD
                        );

        return context.amount().compareTo(threshold) >= 0;
    }
}