package org.libprunus.buildguard.report;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.libprunus.buildguard.rule.RuleResult;

public record PublicationSettlement(
        String module, Map<String, String> materials, Set<String> runtimeComponents, List<RuleResult> ruleResults) {
    public static final String FIXTURE_RULE = "production-fixture-references";
    public static final String DATA_RULE = "release-artifact-data";
    public static final Set<String> RULES = Set.of(DATA_RULE, FIXTURE_RULE);
}
