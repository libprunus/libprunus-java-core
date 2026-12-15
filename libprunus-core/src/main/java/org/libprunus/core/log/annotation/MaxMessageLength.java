package org.libprunus.core.log.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.log.LogRenderingPolicy;

/**
 * Limits the maximum rendered length of a complete log message produced by a logging call site.
 *
 * <p>{@code @MaxMessageLength} imposes a single unified budget on the total output accumulated across
 * all arguments in one log statement.
 *
 * <p>The total rendered length is a strict upper bound: at every externally observable point the
 * message length will not exceed {@code value()}. To honor that bound under pressure, the runtime
 * may sacrifice marker presence, marker content, and the visual integrity of any trailing escape
 * sequence (for example, a {@code \\uXXXX} emitted from a {@code char[]} or single-{@code char}
 * render path may be cut mid-sequence at the truncation point). Do not base business processing on
 * final length, marker presence, or marker content.
 *
 * <p>Value semantics:
 *
 * <ul>
 *   <li>negative: invalid
 *   <li>nonnegative and below {@value #MIN_VALUE}: normalized to {@value #MIN_VALUE}
 *   <li>from {@value #MIN_VALUE} to {@value #MAX_VALUE}: strict upper bound on rendered message length
 *   <li>above {@value #MAX_VALUE}: invalid
 * </ul>
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
public @interface MaxMessageLength {

    @NotApi
    int MIN_VALUE = LogRenderingPolicy.MINIMUM_MESSAGE_LENGTH;

    @NotApi
    int MAX_VALUE = LogRenderingPolicy.MAXIMUM_MESSAGE_LENGTH;

    @NotApi
    int DEFAULT_VALUE = LogRenderingPolicy.DEFAULT_MESSAGE_LENGTH;

    /**
     * The maximum total log message length.
     *
     * @return the maximum length value
     */
    int value();
}
