package org.libprunus.core.log.runtime;

import java.lang.invoke.MethodHandles;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.log.LogRenderingPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class LogRuntime {

    private static volatile Supplier<LogRuntimeConfig> activeConfigSupplier = () -> LogRuntimeConfig.DEFAULT;

    private static volatile AbstractLogConfig boundConfig = AbstractLogConfig.DEFAULT;
    private static volatile int boundMaxMessageLength = AbstractLogConfig.DEFAULT.getMaxMessageLength();
    private static volatile boolean bindingInitialized;

    private static final ConcurrentMap<ClassLoader, CompletableFuture<Void>> STARTS = new ConcurrentHashMap<>();
    private static @Nullable WeakReference<ClassLoader> initializedLoader;

    private LogRuntime() {
        throw new UnsupportedOperationException();
    }

    /**
     * Publishes the compile-time binding (max message length, type whitelist) for the JVM.
     *
     * <p>Once-only: a second call throws {@link IllegalStateException}. After a successful return,
     * {@link #getGlobalMaxMessageLength()} and {@link #globalConfigBinding()} are stable for the
     * JVM lifetime.
     *
     * @param bindingConfig non-null binding; {@code getMaxMessageLength()} must be within
     *                      the bounds in {@link LogRenderingPolicy}. An out-of-range
     *                      value throws {@link IllegalArgumentException} without mutating state.
     * @throws NullPointerException     if {@code bindingConfig} is {@code null}.
     * @throws IllegalStateException    if a previous call already succeeded.
     * @throws IllegalArgumentException if the binding reports an out-of-range max length.
     */
    @NotApi
    public static synchronized void initializeBinding(AbstractLogConfig bindingConfig) {
        Objects.requireNonNull(bindingConfig, "bindingConfig must not be null");
        if (bindingInitialized) {
            throw new IllegalStateException("LogRuntime binding has already been initialized");
        }
        int validatedLength = validateMaxMessageLength(bindingConfig.getMaxMessageLength());
        boundConfig = bindingConfig;
        boundMaxMessageLength = validatedLength;
        bindingInitialized = true;
    }

    /**
     * Initializes the binding from the first {@link AbstractLogConfig} provider visible to
     * {@code classLoader}. An empty provider stream leaves the binding state unchanged.
     *
     * @param classLoader the non-null classloader to scan.
     * @throws NullPointerException  if {@code classLoader} is {@code null}.
     * @throws IllegalStateException if provider discovery, construction, or binding fails.
     */
    @NotApi
    public static void invokeCallsiteBinding(ClassLoader classLoader) {
        Objects.requireNonNull(classLoader, "classLoader must not be null");
        if (Thread.holdsLock(LogRuntime.class)) {
            throw new IllegalStateException("Recursive callsite binding");
        }
        var attempt = new CompletableFuture<Void>();
        var existing = STARTS.putIfAbsent(classLoader, attempt);
        if (existing != null) {
            try {
                existing.join();
            } catch (CompletionException failed) {
                if (failed.getCause() instanceof RuntimeException cause) {
                    throw cause;
                }
                if (failed.getCause() instanceof Error cause) {
                    throw cause;
                }
                throw failed;
            }
            return;
        }
        try {
            discoverAndBind(classLoader);
            attempt.complete(null);
        } catch (RuntimeException | Error failure) {
            attempt.completeExceptionally(failure);
            throw failure;
        } finally {
            STARTS.remove(classLoader, attempt);
        }
    }

    private static synchronized void discoverAndBind(ClassLoader classLoader) {
        if (bindingInitialized && initializedLoader != null && initializedLoader.refersTo(classLoader)) {
            return;
        }
        String providerClassName = null;
        try {
            var firstProvider = ServiceLoader.load(AbstractLogConfig.class, classLoader).stream()
                    .findFirst();
            if (firstProvider.isEmpty()) {
                return;
            }
            var provider = firstProvider.get();
            providerClassName = provider.type().getName();
            if (!bindingInitialized || provider.type() != boundConfig.getClass()) {
                initializeBinding(provider.get());
            }
            initializedLoader = new WeakReference<>(classLoader);
        } catch (ServiceConfigurationError | LinkageError | RuntimeException failure) {
            String targetInfo = providerClassName == null ? "" : " for target class: [" + providerClassName + "]";
            throw new IllegalStateException("Failed to invoke callsite binding" + targetInfo, failure);
        }
    }

    @NotApi
    public static int getGlobalMaxMessageLength() {
        return boundMaxMessageLength;
    }

    @NotApi
    public static boolean isBindingInitialized() {
        return bindingInitialized;
    }

    static AbstractLogConfig globalConfigBinding() {
        return boundConfig;
    }

    private static int validateMaxMessageLength(int maxLength) {
        if (maxLength < LogRenderingPolicy.MINIMUM_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("binding maxMessageLength must be >= "
                    + LogRenderingPolicy.MINIMUM_MESSAGE_LENGTH + ": " + maxLength);
        }
        if (maxLength > LogRenderingPolicy.MAXIMUM_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("binding maxMessageLength must be <= "
                    + LogRenderingPolicy.MAXIMUM_MESSAGE_LENGTH + ": " + maxLength);
        }
        return maxLength;
    }

    /**
     * Links {@link #isEnabled()} to the logging data plane, the live configuration source.
     * {@code ConfigurationRepository} supplies its current snapshot's log settings on each read.
     * Replacing the supplier leaves the compile-time binding unchanged.
     */
    public static synchronized void linkToDataPlane(Supplier<LogRuntimeConfig> configSupplier) {
        activeConfigSupplier = Objects.requireNonNull(configSupplier, "configSupplier must not be null");
    }

    public static boolean isEnabled() {
        return activeConfigSupplier.get().enabled();
    }

    /** The dynamic constant bootstrap signature requires {@code name} and {@code type} even though both are unused. */
    @NotApi
    public static Logger condyLoggerFactory(MethodHandles.Lookup lookup, String name, Class<?> type, String ownerName) {
        if (ownerName != null && !ownerName.isBlank()) {
            return LoggerFactory.getLogger(ownerName);
        }
        return LoggerFactory.getLogger(lookup.lookupClass());
    }

    @NotApi
    public static ClassValue<Boolean> buildWhitelistCache(String[] whitelistNames) {
        Objects.requireNonNull(whitelistNames, "whitelistNames must not be null");
        Set<String> nameSet = HashSet.newHashSet(whitelistNames.length);
        for (String name : whitelistNames) {
            Objects.requireNonNull(name, "whitelistNames must not contain null entries");
            if (!nameSet.add(name)) {
                throw new IllegalArgumentException("whitelistNames contains duplicate entry: [" + name + "]");
            }
        }
        Set<String> immutable = Set.copyOf(nameSet);
        return new ClassValue<>() {
            @Override
            protected Boolean computeValue(Class<?> type) {
                return isWhitelistedImpl(type, immutable, Collections.newSetFromMap(new IdentityHashMap<>()));
            }
        };
    }

    @NotApi
    public static boolean isWhitelistedCached(Class<?> c, ClassValue<Boolean> cache) {
        return c != null && cache.get(c);
    }

    /** The visited set prevents repeated traversal of shared interfaces in diamond hierarchies. */
    private static boolean isWhitelistedImpl(Class<?> c, Set<String> names, Set<Class<?>> visited) {
        if (!visited.add(c)) {
            return false;
        }
        if (names.contains(c.getName())) {
            return true;
        }

        Class<?> superclass = c.getSuperclass();
        if (superclass != null && isWhitelistedImpl(superclass, names, visited)) {
            return true;
        }

        for (Class<?> iface : c.getInterfaces()) {
            if (isWhitelistedImpl(iface, names, visited)) {
                return true;
            }
        }

        return false;
    }
}
