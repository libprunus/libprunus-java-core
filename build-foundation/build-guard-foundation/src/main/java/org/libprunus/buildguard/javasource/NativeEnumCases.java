package org.libprunus.buildguard.javasource;

import org.libprunus.buildguard.rule.RuleResult;

public record NativeEnumCases(RuleResult result) {
    public static final String ID = "enum-switch-missing-cases";

    public NativeEnumCases {
        if (!ID.equals(result.ruleId())
                || result.findings().stream().anyMatch(finding -> !ID.equals(finding.ruleId()))) {
            throw new IllegalArgumentException("Unexpected native enum diagnostic owner");
        }
    }
}
