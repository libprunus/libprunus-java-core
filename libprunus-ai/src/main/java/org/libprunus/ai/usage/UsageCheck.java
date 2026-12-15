package org.libprunus.ai.usage;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.USAGE;

import java.util.Set;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public record UsageCheck(UsageIssue issue, Set<Dimension> affected) {
    public UsageCheck {
        BuilderLifecycle.require(issue, "usage issue", USAGE);
        affected = Set.copyOf(BuilderLifecycle.require(affected, "affected dimensions", USAGE, PLURAL));
        if (affected.isEmpty()) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "affected dimensions",
                    new IllegalArgumentException("A usage check needs affected dimensions"));
        }
    }
}
