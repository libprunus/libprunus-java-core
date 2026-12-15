package org.libprunus.core.log.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.libprunus.core.log.LogRenderingPolicy;

/**
 * Declares a whitelist of value types allowed to invoke {@code toString()}.
 *
 * <p>Specialized renderers take precedence over direct {@code toString()} calls.
 *
 * <p>Matching is hierarchy-aware at runtime: a value is considered whitelisted when its concrete
 * type, any superclass, or any implemented interface matches a configured type.
 *
 * <p>Duplicate configured types are deduplicated during configuration processing while preserving
 * declaration order.
 *
 * <p>Prefer a shared supertype when all its subtypes may be rendered directly.
 *
 * <p>Values without a specialized renderer or a whitelist match fall back to the class name and
 * identity hash.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface DirectToStringWhitelist {

    Class<?>[] CORE_BUILTIN = LogRenderingPolicy.CORE_BUILTIN;

    /**
     * The array of types allowed to be rendered directly via {@code toString()}.
     *
     * @return class types allowed for direct toString rendering
     */
    Class<?>[] value();
}
