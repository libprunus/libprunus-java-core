package org.libprunus.ai.logging;

import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class RuleRefusal {

    private static final Logger LOGGER = LoggerFactory.getLogger(RuleRefusal.class);

    private RuleRefusal() {}

    public static void record(RefusalRule rule, String subject) {
        record(LOGGER, rule, subject);
    }

    @NotApi
    public static void record(@Nullable Logger logger, RefusalRule rule, String subject) {
        (logger == null ? LOGGER : logger).debug("Refused by {} ({})", rule.label(), subject);
    }

    @NotApi
    public static <T> T refused(RefusalRule rule, String subject, T result) {
        return refused(LOGGER, rule, subject, result);
    }

    @NotApi
    public static <T> T refused(@Nullable Logger logger, RefusalRule rule, String subject, T result) {
        record(logger, rule, subject);
        return result;
    }
}
