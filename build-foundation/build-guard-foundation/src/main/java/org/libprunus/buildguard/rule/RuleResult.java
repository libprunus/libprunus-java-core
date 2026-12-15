package org.libprunus.buildguard.rule;

import java.util.List;

/**
 * The findings produced by a rule.
 *
 * @param ruleId the rule identifier
 * @param findings the findings the rule reported
 */
public record RuleResult(String ruleId, List<Finding> findings) {}
