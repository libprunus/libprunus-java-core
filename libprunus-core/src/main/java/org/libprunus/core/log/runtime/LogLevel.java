package org.libprunus.core.log.runtime;

import java.util.Arrays;
import java.util.Locale;
import org.libprunus.core.annotation.NotApi;
import org.slf4j.Logger;

/**
 * Per-callsite logging level enum delegating to SLF4J's {@link Logger} predicates.
 */
public enum LogLevel {
    TRACE {
        @Override
        public boolean isEnabled(Logger logger) {
            return logger.isTraceEnabled();
        }
    },
    DEBUG {
        @Override
        public boolean isEnabled(Logger logger) {
            return logger.isDebugEnabled();
        }
    },
    INFO {
        @Override
        public boolean isEnabled(Logger logger) {
            return logger.isInfoEnabled();
        }
    },
    WARN {
        @Override
        public boolean isEnabled(Logger logger) {
            return logger.isWarnEnabled();
        }
    },
    ERROR {
        @Override
        public boolean isEnabled(Logger logger) {
            return logger.isErrorEnabled();
        }
    },
    OFF {
        @Override
        public boolean isEnabled(Logger logger) {
            return false;
        }

        @Override
        public String isEnabledMethodName() {
            throw new IllegalStateException("OFF level should be skipped before level check");
        }

        @Override
        public String fluentMethodName() {
            throw new IllegalStateException("OFF level should be skipped before fluent invocation");
        }
    };

    public abstract boolean isEnabled(Logger logger);

    @NotApi
    public String isEnabledMethodName() {
        return Slf4jMethodNames.BY_LEVEL[ordinal()].enabled;
    }

    @NotApi
    public String fluentMethodName() {
        return Slf4jMethodNames.BY_LEVEL[ordinal()].fluent;
    }

    private record Slf4jMethodNames(String enabled, String fluent) {
        private static final Slf4jMethodNames[] BY_LEVEL =
                Arrays.stream(values()).map(Slf4jMethodNames::forLevel).toArray(Slf4jMethodNames[]::new);

        private static Slf4jMethodNames forLevel(LogLevel level) {
            String name = level.name();
            String suffix = name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT);
            return new Slf4jMethodNames("is" + suffix + "Enabled", "at" + suffix);
        }
    }
}
