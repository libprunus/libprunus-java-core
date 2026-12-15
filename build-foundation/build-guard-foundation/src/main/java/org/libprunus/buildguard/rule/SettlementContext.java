package org.libprunus.buildguard.rule;

import org.libprunus.buildguard.source.FactKey;

public interface SettlementContext {

    CheckContext input();

    <T> T fact(FactKey<T> key);

    RuleResult result(String ruleId);
}
