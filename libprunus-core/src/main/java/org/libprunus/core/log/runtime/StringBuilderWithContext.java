package org.libprunus.core.log.runtime;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import org.libprunus.core.annotation.NotApi;
import org.slf4j.spi.LoggingEventBuilder;

/**
 * A single-threaded rendering context with a strict message length bound. Read {@link #isTruncated()}
 * to detect truncation because the first audit marker wins and may fit only partially or be absent.
 *
 * <p>All contexts of the same loaded {@code StringBuilderWithContext} class share a cached renderer
 * per non-String value class. Resets and whitelist changes leave cached selections intact.
 */
public final class StringBuilderWithContext {
    private static final String TRUNCATION_SUFFIX = "...";
    private static final int TRUNCATION_SUFFIX_LENGTH = TRUNCATION_SUFFIX.length();
    private static final char[] HEX_DIGITS = "0123456789ABCDEF".toCharArray();

    static final String STACK_OVERFLOW_MARKER = "...[SOE]";
    static final String CONCURRENT_MODIFICATION_MARKER = "...[CME]";
    static final String RENDER_TRUNCATION_MARKER = "...[TRUNCATED])";

    private static final NonSealedTypeRenderer ENUM_RENDERER = (c, v) -> c.append(((Enum<?>) v).name());
    private static final NonSealedTypeRenderer CHAR_SEQUENCE_RENDERER = (c, v) -> c.append((CharSequence) v);
    private static final NonSealedTypeRenderer NUMBER_OR_WHITELIST_RENDERER = (c, v) -> c.appendFallbackString(v);
    private static final ClassValue<TypeRenderer> RENDERER_CACHE = new ClassValue<>() {
        @Override
        protected TypeRenderer computeValue(Class<?> type) {
            return resolveRenderer(type);
        }
    };

    static final int MAX_RENDER_DEPTH = 16;
    static final String MAX_DEPTH_MARKER = "...[MAX_DEPTH]";

    final StringBuilder builder;
    private int maxMessageLength;
    private boolean truncated;
    private boolean auditMarkerAppended;
    private int renderDepth;

    StringBuilderWithContext(StringBuilder builder) {
        this.builder = Objects.requireNonNull(builder, "builder must not be null");
    }

    /**
     * Sets the strict length budget for this context.
     *
     * <p>If the new bound is below the current {@code builder.length()}, the buffer is
     * truncated in place via the same algorithm as render-time overflow ({@code "..."}
     * suffix appended within the new bound, surrogate-pair safe), and
     * {@link #isTruncated()} becomes {@code true}.
     *
     * @param maxMessageLength non-negative new bound.
     * @throws IllegalArgumentException if {@code maxMessageLength < 0}.
     */
    @NotApi
    public void setMaxMessageLength(int maxMessageLength) {
        if (maxMessageLength < 0) {
            throw new IllegalArgumentException("maxMessageLength must be non-negative, got " + maxMessageLength);
        }
        this.maxMessageLength = maxMessageLength;
        if (builder.length() > maxMessageLength) {
            triggerTruncationBase();
        }
    }

    void reset(int maxMessageLength) {
        this.builder.setLength(0);
        this.maxMessageLength = maxMessageLength;
        this.truncated = false;
        this.auditMarkerAppended = false;
        this.renderDepth = 0;
    }

    public boolean isTruncated() {
        return truncated;
    }

    boolean enterRenderDepth() {
        if (truncated) return false;
        if (renderDepth >= MAX_RENDER_DEPTH) {
            forceAppendAuditMarker(MAX_DEPTH_MARKER);
            return false;
        }
        renderDepth++;
        return true;
    }

    void exitRenderDepth() {
        renderDepth--;
    }

    @NotApi
    public void render(Object value) {
        if (truncated) return;
        try {
            appendObjectTo(value);
        } catch (Throwable error) {
            handleRenderError(this, error);
        }
    }

    boolean appendObjectTo(Object value) {
        if (truncated) return false;
        if (value == null) {
            return append("null");
        }

        Class<?> clazz = value.getClass();
        if (clazz == String.class) {
            return append((String) value);
        }
        RENDERER_CACHE.get(clazz).render(this, value);
        return !truncated;
    }

    boolean prependSeparator() {
        if (truncated) return false;
        if (maxMessageLength - builder.length() < 2) {
            return triggerTruncationBase();
        }
        builder.append(", ");
        return true;
    }

    void appendThrowableFallback(Throwable throwable) {
        if (throwable == null || truncated) return;
        if (throwable instanceof StackOverflowError) {
            forceAppendAuditMarker(STACK_OVERFLOW_MARKER);
            return;
        }
        if (append("...[")) {
            append(throwable.getClass().getName());
            append(']');
        }
    }

    @NotApi
    public boolean append(String text) {
        return append((CharSequence) text);
    }

    public boolean append(CharSequence value) {
        if (truncated) return false;
        if (builder.length() >= maxMessageLength) return triggerTruncationBase();
        CharSequence text = value == null ? "null" : value;
        int length = text.length();
        char pending = 0;
        for (int index = 0; index < length; index++) {
            if (builder.length() >= maxMessageLength) return triggerTruncationBase();
            char unit = text.charAt(index);
            if (pending != 0) {
                if (Character.isLowSurrogate(unit)) {
                    if (maxMessageLength - builder.length() < 2) return triggerTruncationBase();
                    builder.append(pending).append(unit);
                    pending = 0;
                    continue;
                }
                if (!appendSurrogateEscape(pending)) return false;
                pending = 0;
            }
            if (Character.isHighSurrogate(unit)) {
                pending = unit;
            } else if (!append(unit)) {
                return false;
            }
        }
        return pending == 0 || appendSurrogateEscape(pending);
    }

    @NotApi
    public boolean append(boolean value) {
        if (truncated) return false;
        int checkpoint = builder.length();
        builder.append(value);
        return completePrimitiveAppend(checkpoint);
    }

    boolean append(byte value) {
        if (truncated) return false;
        int checkpoint = builder.length();
        builder.append(value);
        return completePrimitiveAppend(checkpoint);
    }

    @NotApi
    public boolean append(char value) {
        if (truncated) return false;
        if (builder.length() < maxMessageLength) {
            if (Character.isSurrogate(value)) {
                return appendSurrogateEscape(value);
            }
            builder.append(value);
            return true;
        }
        return triggerTruncationBase();
    }

    boolean append(short value) {
        if (truncated) return false;
        int checkpoint = builder.length();
        builder.append(value);
        return completePrimitiveAppend(checkpoint);
    }

    @NotApi
    public boolean append(int value) {
        if (truncated) return false;
        int checkpoint = builder.length();
        builder.append(value);
        return completePrimitiveAppend(checkpoint);
    }

    @NotApi
    public boolean append(long value) {
        if (truncated) return false;
        int checkpoint = builder.length();
        builder.append(value);
        return completePrimitiveAppend(checkpoint);
    }

    @NotApi
    public boolean append(float value) {
        if (truncated) return false;
        int checkpoint = builder.length();
        builder.append(value);
        return completePrimitiveAppend(checkpoint);
    }

    @NotApi
    public boolean append(double value) {
        if (truncated) return false;
        int checkpoint = builder.length();
        builder.append(value);
        return completePrimitiveAppend(checkpoint);
    }

    private boolean completePrimitiveAppend(int checkpoint) {
        if (builder.length() <= maxMessageLength) return true;
        builder.setLength(checkpoint);
        return triggerTruncationBase();
    }

    boolean appendFallbackString(Object value) {
        if (truncated) return false;
        try {
            return append(String.valueOf(value));
        } catch (Throwable throwable) {
            handleRenderError(this, throwable);
            return false;
        }
    }

    void forceAppendAuditMarker(String marker) {
        if (auditMarkerAppended) return;
        auditMarkerAppended = true;
        truncated = true;
        int markerLength = marker.length();
        if (builder.length() + markerLength <= maxMessageLength) {
            builder.append(marker);
        } else {
            int cutPoint = adjustCutPointForSurrogate(builder, Math.max(0, maxMessageLength - markerLength));
            builder.setLength(cutPoint);
            int toAppend = Math.min(markerLength, maxMessageLength - builder.length());
            if (toAppend > 0) {
                builder.append(marker, 0, adjustCutPointForSurrogate(marker, toAppend));
            }
        }
    }

    @NotApi
    public void markRenderTruncation() {
        forceAppendAuditMarker(RENDER_TRUNCATION_MARKER);
    }

    private boolean triggerTruncationBase() {
        truncated = true;
        int targetLength = maxMessageLength - TRUNCATION_SUFFIX_LENGTH;
        if (builder.length() <= targetLength) {
            builder.append(TRUNCATION_SUFFIX);
        } else {
            int cutPoint = adjustCutPointForSurrogate(builder, Math.max(0, targetLength));
            builder.setLength(cutPoint);
            int toAppend = Math.min(TRUNCATION_SUFFIX_LENGTH, maxMessageLength - cutPoint);
            if (toAppend > 0) {
                builder.append(TRUNCATION_SUFFIX, 0, toAppend);
            }
        }
        return false;
    }

    private boolean appendSurrogateEscape(char value) {
        if (maxMessageLength - builder.length() >= 6) {
            builder.append('\\')
                    .append('u')
                    .append(HEX_DIGITS[(value >>> 12) & 0xF])
                    .append(HEX_DIGITS[(value >>> 8) & 0xF])
                    .append(HEX_DIGITS[(value >>> 4) & 0xF])
                    .append(HEX_DIGITS[value & 0xF]);
            return true;
        }
        return triggerTruncationBase();
    }

    private static int adjustCutPointForSurrogate(CharSequence value, int cutPoint) {
        if (cutPoint <= 0 || cutPoint >= value.length()) return cutPoint;
        if (Character.isHighSurrogate(value.charAt(cutPoint - 1))) return cutPoint - 1;
        return cutPoint;
    }

    @NotApi
    @Override
    public String toString() {
        return builder.toString();
    }

    @NotApi
    public void logAndRelease(LoggingEventBuilder event) {
        try {
            event.log(builder.toString());
        } finally {
            StringBuilderPool.release(this);
        }
    }

    @NotApi
    public static void reportLoggingFailure(String ownerAndMethod, Throwable throwable) {
        LoggingFailureReporter.instance().offer(ownerAndMethod, throwable);
    }

    /** Rethrows errors except stack overflow and renders a fallback for all other failures.
     * Callers remain responsible for cleanup. */
    static void handleRenderError(StringBuilderWithContext context, Throwable throwable) {
        if (throwable instanceof Error error && !(error instanceof StackOverflowError)) {
            throw error;
        }
        context.appendThrowableFallback(throwable);
    }

    @NotApi
    public static void handleRenderFailure(
            String ownerAndMethod, StringBuilderWithContext stringBuilder, Throwable throwable) {
        if (stringBuilder != null) {
            StringBuilderPool.release(stringBuilder);
        }
        if (throwable instanceof Error error && !(error instanceof StackOverflowError)) {
            throw error;
        }
        reportLoggingFailure(ownerAndMethod, throwable);
    }

    @NotApi
    public static String recoverToStringFallback(
            String ownerAndMethod, StringBuilderWithContext stringBuilder, Throwable throwable) {
        if (throwable instanceof Error error && !(error instanceof StackOverflowError)) {
            if (stringBuilder != null) StringBuilderPool.release(stringBuilder);
            throw error;
        }
        String fallback = "";
        if (stringBuilder != null) {
            try {
                fallback = stringBuilder.builder.toString();
            } catch (Throwable toStringFailure) {
                if (toStringFailure instanceof Error error && !(error instanceof StackOverflowError)) {
                    if (throwable != null) {
                        error.addSuppressed(throwable);
                    }
                    reportLoggingFailure(ownerAndMethod, error);
                    StringBuilderPool.release(stringBuilder);
                    throw error;
                }
                reportLoggingFailure(ownerAndMethod, toStringFailure);
            }
            StringBuilderPool.release(stringBuilder);
        }
        if (throwable != null) {
            reportLoggingFailure(ownerAndMethod, throwable);
        }
        return fallback;
    }

    private static TypeRenderer resolveRenderer(Class<?> type) {
        TypeRenderer exact = ExactTypeRenderers.find(type);
        if (exact != null) {
            return exact;
        }
        if (Loggable.class.isAssignableFrom(type)) {
            return LoggableRenderer.INSTANCE;
        }
        if (type.isArray()) {
            return ObjectArrayRenderer.INSTANCE;
        }
        if (Collection.class.isAssignableFrom(type)) {
            return CollectionRenderer.INSTANCE;
        }
        if (Map.class.isAssignableFrom(type)) {
            return MapRenderer.INSTANCE;
        }
        if (Enum.class.isAssignableFrom(type)) {
            return ENUM_RENDERER;
        }
        if (CharSequence.class.isAssignableFrom(type)) {
            return CHAR_SEQUENCE_RENDERER;
        }
        if (Number.class.isAssignableFrom(type)
                || LogRuntime.globalConfigBinding().isWhitelisted(type)) {
            return NUMBER_OR_WHITELIST_RENDERER;
        }
        return IdentityRenderer.INSTANCE;
    }
}
