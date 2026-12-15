package org.libprunus.core.log.runtime.fixture

import org.libprunus.core.log.runtime.StringBuilderWithContext

final class BudgetContextBuilder {

    static StringBuilderWithContext contextWithBudget(StringBuilder builder, int maxMessageLength) {
        def context = new StringBuilderWithContext(builder)
        context.setMaxMessageLength(maxMessageLength < 0 ? Integer.MAX_VALUE : maxMessageLength)
        context
    }
}
