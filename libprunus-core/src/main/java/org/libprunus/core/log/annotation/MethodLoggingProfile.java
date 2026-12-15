package org.libprunus.core.log.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.libprunus.core.log.runtime.LogLevel;

/**
 * Routing rule that maps classes to a complete method logging configuration.
 *
 * <p>A profile is declared on a {@link LogRegistry} class. A matching profile determines both the
 * additional logging fields and the entry/exit log levels for that class.
 *
 * <h2 id="profile-selection">Profile selection</h2>
 *
 * <p>These rules apply independently to method logging and {@link ToStringProfile} profiles.
 * Declaration order has no semantic meaning. Multiple profiles of the same kind matching one class
 * are a configuration error.
 *
 * <p>Selector entries are trimmed and empty entries are discarded. A package prefix matches the
 * exact package or any subpackage. A single trailing dot is optional.
 *
 * <p>A profile matches a class only when all three conditions hold:
 *
 * <ul>
 *   <li>At least one {@link #includePackages() included prefix} matches the package.
 *   <li>No {@link #excludePackages() excluded prefix} matches the package.
 *   <li>The class name without its package ends with at least one
 *       {@link #includeClassSuffixes() included suffix}.
 * </ul>
 *
 * <p>An empty include or suffix list matches no classes. An empty exclude list permits every
 * package that matched an include. To give a child package its own profile, exclude it from the
 * parent profile and declare a separate profile for the child package.
 *
 * <p>The container annotation {@link MethodLoggingProfiles} is generated automatically by the
 * compiler when multiple profiles are declared.
 *
 * <h2 id="log-levels">Log levels</h2>
 *
 * <p>Entry and exit both default to {@link LogLevel#INFO} and can be configured independently.
 * The configured level is the emitted line's severity, which the logging backend uses to decide
 * whether to write it. {@link LogLevel#OFF} suppresses the corresponding phase regardless of
 * backend configuration.
 *
 * <h2>Eligible methods</h2>
 *
 * <p>Entry/exit logging is applied to {@code public} instance methods of a matched class. The
 * following method shapes are <b>excluded</b>:
 *
 * <ul>
 *   <li>static methods;
 *   <li>constructors;
 *   <li>non-public methods ({@code protected}, package-private, {@code private});
 *   <li>synthetic methods and bridge methods (including the synthetic method generated for a
 *       lambda expression);
 *   <li>overrides of methods declared on {@link Object} (such as {@code equals},
 *       {@code hashCode}, {@code toString}).
 * </ul>
 *
 * <p>Family annotations ({@link Sensitive}, {@link DoNotLog}, {@link DoLog}) declared on
 * excluded methods or on their parameters are silently ignored at the corresponding scope
 * &mdash; they are not a configuration error.
 *
 * <h2>Per-call emit format</h2>
 *
 * <p>Each call site under this contract emits two lines (subject to the configured {@link #entryLevel()} /
 * {@link #exitLevel()} and the resolved policy from {@link Sensitive} / {@link DoNotLog} /
 * {@link DoLog}): an ENTER line carrying the parameter slots and an EXIT line carrying the
 * return value slot, each prefixed by {@code SimpleName.method}.
 *
 * <p>{@code SimpleName} is the simple name of the <em>declaring class</em> of the executing
 * method &mdash; not the runtime receiver class. See {@link Sensitive} for the declaration-class
 * chain rule.
 *
 * <p><b>Why declaring class, not runtime receiver:</b> the family-resolution algorithm (see
 * {@link Sensitive}) operates on the declaration-class chain. The SimpleName reported in
 * ENTER/EXIT must match the class whose annotations governed the resolution, so that a log
 * reader can trace "why was this masked / dropped / passed through" back to a specific
 * source-code declaration. Reporting the runtime receiver class would decouple log identity
 * from policy identity, leaving the reader unable to map a rendered slot back to the annotations
 * that produced it.
 *
 * <p>For <b>void-returning methods</b>, the EXIT line omits the {@code value=} slot entirely:
 * {@code |< [EXIT] SimpleName.method()}. The return-target family resolution does not apply to
 * void methods.
 *
 * <h3>Exceptional control flow</h3>
 *
 * <p>When an instrumented method throws, ENTER is emitted normally before the body executes.
 * If the body throws, the EXIT line is <b>not</b> emitted, and the exception propagates to the
 * caller unchanged. The framework does not catch, wrap, suppress, or log the exception itself
 * &mdash; exceptions are out of band relative to the ENTER/EXIT contract. The only observable
 * side-effect of instrumentation in an exceptional path is the orphan ENTER line.
 *
 * <h3>Per-parameter and return-value rendering</h3>
 *
 * <p>Per-parameter and return-value rendering follows the effective family resolved by the
 * algorithm in {@link Sensitive}:
 *
 * <ul>
 *   <li>{@link Sensitive}: parameter or return value renders as the masked sentinel.
 *   <li>{@link DoNotLog} at parameter scope: the parameter slot is dropped from the ENTER line;
 *       the method still emits ENTER and EXIT.
 *   <li>{@link DoNotLog} at method scope: see {@link DoNotLog} for the per-target rendering
 *       rule and the whole-method rendering optimization.
 *   <li>{@link DoLog} (or no family annotation anywhere in the chain): rendered verbatim.
 * </ul>
 *
 * <h2>Override and super-call chain</h2>
 *
 * <p>Each class's ENTER/EXIT pair is bound to the method as declared on that class. A subclass
 * override is a distinct method declaration; calling the method on a subclass instance emits
 * the override's ENTER/EXIT, not the parent's.
 *
 * <p>When an override body delegates to {@code super.method(...)}, the parent's method
 * declaration is invoked, which emits its own ENTER/EXIT pair. The resulting sequence on a
 * typical inheritance chain is last-in-first-out: ENTER lines run from the subclass up to the
 * root declaration, and EXIT lines unwind in the reverse order.
 *
 * <p>If a particular layer's effective family resolves to {@link DoNotLog}, that layer
 * contributes neither ENTER nor EXIT, but the super-call chain still runs through it; remaining
 * layers continue to emit normally.
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
@Repeatable(MethodLoggingProfiles.class)
public @interface MethodLoggingProfile {

    /**
     * Package name prefixes to include. See the <a href="#profile-selection">profile selection rules</a>.
     *
     * @return package name prefixes to include
     */
    String[] includePackages() default {};

    /**
     * Package name prefixes to exclude. See the <a href="#profile-selection">profile selection rules</a>.
     *
     * @return package name prefixes to exclude
     */
    String[] excludePackages() default {};

    /**
     * Class name suffixes to include. See the <a href="#profile-selection">profile selection rules</a>.
     *
     * @return class name suffixes to include
     */
    String[] includeClassSuffixes() default {};

    /**
     * Names of fields to include in method logging for matching classes.
     *
     * <p>Each name must correspond to a {@link MethodLoggingField} declared on the same {@link
     * LogRegistry} class; referencing an unknown name is a configuration error.
     *
     * <p>An empty array is valid: the profile still matches classes, but no additional fields are
     * written to the log entry.
     *
     * <p><b>Appearance in ENTER lines:</b> extractor fields are emitted <em>after</em> the
     * method's own parameters. Each field renders as {@code name=value} separated by
     * {@code ", "}. Extractor fields do <b>not</b> appear on EXIT lines.
     *
     * @return the field names to include in method logging
     */
    String[] fields() default {};

    /**
     * Log level for the entry phase. See the <a href="#log-levels">log level rules</a>.
     *
     * @return the entry log level
     */
    LogLevel entryLevel() default LogLevel.INFO;

    /**
     * Log level for the exit phase. See the <a href="#log-levels">log level rules</a>.
     *
     * @return the exit log level
     */
    LogLevel exitLevel() default LogLevel.INFO;
}
