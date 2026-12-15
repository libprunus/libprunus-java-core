package org.libprunus.core.log.runtime;

import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.log.LogRenderingPolicy;

@NotApi
public abstract class AbstractLogConfig {

    private static final Class<?>[] DEFAULT_WHITELIST = LogRenderingPolicy.CORE_BUILTIN.clone();

    static final AbstractLogConfig DEFAULT = new AbstractLogConfig() {
        @Override
        public int getMaxMessageLength() {
            return LogRenderingPolicy.DEFAULT_MESSAGE_LENGTH;
        }

        @Override
        public boolean isWhitelisted(Class<?> type) {
            if (type == null) {
                return false;
            }
            for (Class<?> allowedType : DEFAULT_WHITELIST) {
                if (allowedType.isAssignableFrom(type)) {
                    return true;
                }
            }
            return false;
        }
    };

    protected AbstractLogConfig() {}

    public abstract int getMaxMessageLength();

    public abstract boolean isWhitelisted(Class<?> type);
}
