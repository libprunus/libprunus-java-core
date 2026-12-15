package org.libprunus.core.log.runtime;

public final class ClasspathBindingProbe extends AbstractLogConfig {

    @Override
    public int getMaxMessageLength() {
        return 2048;
    }

    @Override
    public boolean isWhitelisted(Class<?> type) {
        return type == Integer.class;
    }

    public static void main(String[] args) {
        LogRuntime.invokeCallsiteBinding(ClasspathBindingProbe.class.getClassLoader());

        System.out.println("BINDING_INITIALIZED=" + LogRuntime.isBindingInitialized());
        System.out.println("MAX_LENGTH=" + LogRuntime.getGlobalMaxMessageLength());
        System.out.println(
                "WHITELISTED_INTEGER=" + LogRuntime.globalConfigBinding().isWhitelisted(Integer.class));
        System.out.println(
                "WHITELISTED_STRING=" + LogRuntime.globalConfigBinding().isWhitelisted(String.class));
    }
}
