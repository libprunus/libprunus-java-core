package org.libprunus.core.log;

import java.time.temporal.TemporalAccessor;
import java.util.Date;
import java.util.UUID;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class LogRenderingPolicy {

    public static final int MINIMUM_MESSAGE_LENGTH = 16;

    public static final int MAXIMUM_MESSAGE_LENGTH = 1_048_576;

    public static final int DEFAULT_MESSAGE_LENGTH = 512;

    public static final Class<?>[] CORE_BUILTIN = {
        CharSequence.class,
        Number.class,
        Boolean.class,
        Character.class,
        Enum.class,
        TemporalAccessor.class,
        UUID.class,
        Date.class,
        Class.class
    };

    private LogRenderingPolicy() {}
}
