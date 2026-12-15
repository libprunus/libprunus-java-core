package org.libprunus.core.plugin.aot;

import java.io.Serial;
import net.bytebuddy.build.Plugin.Factory.UsingReflection.ArgumentResolver;
import net.bytebuddy.build.gradle.PluginArgument;
import org.gradle.api.provider.Provider;

final class ProviderPluginArgument extends PluginArgument {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient Provider<String> argumentValue;

    ProviderPluginArgument(int index, Provider<String> argumentValue) {
        super(index);
        this.argumentValue = argumentValue;
    }

    @Override
    public String getValue() {
        return argumentValue.get();
    }

    @Override
    protected ArgumentResolver toArgumentResolver() {
        return new ArgumentResolver.ForIndex(getIndex(), getValue());
    }

    @Serial
    private Object writeReplace() {
        // Gradle snapshots the resolved argument without serializing the provider.
        return new PluginArgument(getIndex(), getValue());
    }
}
