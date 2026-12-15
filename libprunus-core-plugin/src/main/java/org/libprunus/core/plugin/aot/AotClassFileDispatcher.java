package org.libprunus.core.plugin.aot;

import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.bytebuddy.build.Plugin;
import net.bytebuddy.description.modifier.ModifierContributor;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.plugin.aot.classfile.AotClassFileLocatorFactory;
import org.libprunus.core.plugin.aot.classfile.AotCompileContext;
import org.libprunus.core.plugin.aot.log.AotLogByteBuddyPlugin;

public final class AotClassFileDispatcher implements Plugin {

    record RegisteredPlugin(AotDispatcherPluginSlot slot, Plugin plugin) {}

    record DispatcherInputs(
            String registryClass, List<File> classesOutputDir, List<File> classpath, String generatedBindingClass) {}

    private final AotCompileContext context;
    private final List<RegisteredPlugin> plugins;
    private final ClassFileLocator pluginClassFileLocator;
    private final String generatedBindingClass;
    private volatile boolean closed = false;

    public AotClassFileDispatcher(
            String registryClass,
            @Nullable File rootLocation,
            @Nullable File @Nullable [] classpath,
            String generatedBindingClass) {
        this(new DispatcherInputs(
                registryClass,
                toRootList(rootLocation),
                sanitizeClasspath(rootLocation, classpath),
                generatedBindingClass));
    }

    AotClassFileDispatcher(DispatcherInputs inputs) {
        this.context = new AotCompileContext();
        this.generatedBindingClass = inputs.generatedBindingClass();
        this.pluginClassFileLocator = buildClassFileLocator(inputs.classpath(), inputs.classesOutputDir());
        List<RegisteredPlugin> initializedPlugins;
        try {
            initializedPlugins = initPlugins(inputs, this.context, this.pluginClassFileLocator);
        } catch (Throwable t) {
            try {
                this.pluginClassFileLocator.close();
            } catch (IOException e) {
                t.addSuppressed(e);
            }
            throw t;
        }
        this.plugins = initializedPlugins;
    }

    private static List<File> toRootList(@Nullable File rootLocation) {
        if (rootLocation == null) {
            return List.of();
        }
        return List.of(rootLocation);
    }

    private static List<File> sanitizeClasspath(@Nullable File rootLocation, @Nullable File @Nullable [] classpath) {
        if (classpath == null || classpath.length == 0) {
            return List.of();
        }
        File absoluteRoot = rootLocation != null ? rootLocation.getAbsoluteFile() : null;
        Set<File> result = new LinkedHashSet<>();
        for (File file : classpath) {
            if (file != null) {
                File absoluteFile = file.getAbsoluteFile();
                if (!absoluteFile.equals(absoluteRoot)) {
                    result.add(absoluteFile);
                }
            }
        }
        return List.copyOf(result);
    }

    @Override
    public boolean matches(@Nullable TypeDescription target) {
        if (closed || target == null) {
            return false;
        }
        if (target.isModuleType()) {
            var descriptor = target.toModuleDescription();
            return !generatedBindingClass.isEmpty()
                    && descriptor != null
                    && !descriptor.getProvides().containsKey(ABSTRACT_LOG_CONFIG_FQCN);
        }
        return getOrComputePluginMatchMask(target) != 0;
    }

    @Override
    public DynamicType.Builder<?> apply(
            DynamicType.Builder<?> builder, TypeDescription typeDescription, ClassFileLocator classFileLocator) {
        if (closed) {
            return builder;
        }
        if (typeDescription.isModuleType()) {
            return generatedBindingClass.isEmpty() ? builder : addModuleProvider(builder);
        }
        int cached = context.peekMask(typeDescription.getName());
        int mask = AotCompileContext.isMissingMask(cached) ? getOrComputePluginMatchMask(typeDescription) : cached;
        if (mask == 0) {
            return builder;
        }
        DynamicType.Builder<?> currentBuilder = builder;
        for (RegisteredPlugin registeredPlugin : plugins) {
            if ((mask & registeredPlugin.slot().bitMask()) != 0) {
                currentBuilder = registeredPlugin.plugin().apply(currentBuilder, typeDescription, classFileLocator);
            }
        }
        return currentBuilder;
    }

    private DynamicType.Builder<?> addModuleProvider(DynamicType.Builder<?> builder) {
        var descriptor = Objects.requireNonNull(builder.toTypeDescription().toModuleDescription());
        String providerPackage = generatedBindingClass.substring(0, generatedBindingClass.lastIndexOf('.'));
        var packages = descriptor.getPackages();
        var adjusted = builder.adjustModule().provides(ABSTRACT_LOG_CONFIG_FQCN, generatedBindingClass);
        if (!packages.isEmpty() && !packages.contains(providerPackage)) {
            adjusted = adjusted.packages(providerPackage);
        }
        // Byte Buddy 1.18.17 InstrumentedType.Default.validated needs a zero builder mask even with Module flags.
        return adjusted.modifiers(ModifierContributor.EMPTY_MASK);
    }

    @Override
    public void close() throws IOException {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
        }
        performCleanupAndThrowIfFailed();
    }

    private void performCleanupAndThrowIfFailed() throws IOException {
        IoExceptionAggregator exceptionAggregator = new IoExceptionAggregator();
        for (RegisteredPlugin registeredPlugin : plugins) {
            exceptionAggregator.tryClose(registeredPlugin.plugin());
        }
        try {
            context.clear();
        } finally {
            exceptionAggregator.tryClose(pluginClassFileLocator);
        }
        exceptionAggregator.throwIfNotEmpty();
    }

    private static final class IoExceptionAggregator {
        private @Nullable IOException aggregated;

        void tryClose(Closeable resource) {
            try {
                resource.close();
            } catch (IOException e) {
                add(e);
            }
        }

        private void add(IOException e) {
            if (aggregated == null) {
                aggregated = e;
            } else {
                aggregated.addSuppressed(e);
            }
        }

        void throwIfNotEmpty() throws IOException {
            if (aggregated != null) {
                throw aggregated;
            }
        }
    }

    private int getOrComputePluginMatchMask(TypeDescription target) {
        return context.computeMaskIfAbsent(target.getName(), key -> computeMask(target, plugins));
    }

    private static int computeMask(TypeDescription target, List<RegisteredPlugin> plugins) {
        int computedMask = 0;
        for (RegisteredPlugin registeredPlugin : plugins) {
            if (registeredPlugin.plugin().matches(target)) {
                computedMask |= registeredPlugin.slot().bitMask();
            }
        }
        return computedMask;
    }

    private static List<RegisteredPlugin> initPlugins(
            DispatcherInputs inputs, AotCompileContext context, ClassFileLocator classFileLocator) {
        if (inputs.registryClass().isBlank()) {
            return List.of();
        }
        ClassFileLocator parserLocator = AotClassFileLocatorFactory.withBootLoader(classFileLocator);
        return List.of(new RegisteredPlugin(
                AotDispatcherPluginSlot.LOG,
                new AotLogByteBuddyPlugin(inputs.registryClass(), parserLocator, context)));
    }

    private static ClassFileLocator buildClassFileLocator(List<File> classpath, List<File> classesOutputDir) {
        return AotClassFileLocatorFactory.forWeaving(classesOutputDir, classpath);
    }
}
