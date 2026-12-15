package org.libprunus.ai.search;

import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.HashSet;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public sealed interface SearchDomains permits SearchDomains.All, SearchDomains.Named {

    record All() implements SearchDomains {}

    final class Named implements SearchDomains {

        private final List<DomainName> domains;

        public Named(List<DomainName> domains) {
            this(domains, PROFILE);
        }

        public Named(List<DomainName> domains, ConstructionBounds bounds) {
            requireBounds(bounds);
            String subject = "search domains";
            requireItemCount(
                    BuilderLifecycle.require(domains, subject, DEFAULT, PLURAL).size(),
                    subject,
                    bounds.items(),
                    ITEM_COUNT);
            domains = DEFAULT.copyOf(domains, subject);
            BuilderLifecycle.require(!domains.isEmpty(), "at least one search domain", DEFAULT);
            if (new HashSet<>(domains).size() != domains.size()) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "search domains",
                        new IllegalArgumentException("Search domains must be unique"));
            }
            this.domains = domains;
        }

        public List<DomainName> domains() {
            return domains;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Named value && domains.equals(value.domains);
        }

        @Override
        public int hashCode() {
            return domains.hashCode();
        }

        @Override
        public String toString() {
            return "Named[domains=" + domains + "]";
        }
    }
}
