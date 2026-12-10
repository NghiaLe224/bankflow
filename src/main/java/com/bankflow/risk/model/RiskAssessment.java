package com.bankflow.risk.model;

import java.util.List;
import java.util.Objects;

public record RiskAssessment(
        List<RiskRule> triggeredRules
) {

    public RiskAssessment {
        Objects.requireNonNull(
                triggeredRules,
                "Triggered rules must not be null"
        );
        triggeredRules = List.copyOf(triggeredRules);
    }

    public boolean isSuspicious() {
        return !triggeredRules.isEmpty();
    }
}