package org.libprunus.core.log.runtime;

import java.lang.reflect.Modifier;
import java.util.Map;
import org.jspecify.annotations.Nullable;

final class ExactTypeRenderers {

    private static final Map<Class<?>, NonSealedTypeRenderer> EXACT_RENDERERS = buildExactRenderers();

    private ExactTypeRenderers() {}

    static @Nullable NonSealedTypeRenderer find(Class<?> type) {
        return EXACT_RENDERERS.get(type);
    }

    private static Map<Class<?>, NonSealedTypeRenderer> buildExactRenderers() {
        Map<Class<?>, NonSealedTypeRenderer> renderers = Map.ofEntries(
                Map.entry(boolean[].class, (context, value) -> appendArrayTo(context, (boolean[]) value)),
                Map.entry(byte[].class, (context, value) -> appendArrayTo(context, (byte[]) value)),
                Map.entry(char[].class, (context, value) -> appendArrayTo(context, (char[]) value)),
                Map.entry(short[].class, (context, value) -> appendArrayTo(context, (short[]) value)),
                Map.entry(int[].class, (context, value) -> appendArrayTo(context, (int[]) value)),
                Map.entry(long[].class, (context, value) -> appendArrayTo(context, (long[]) value)),
                Map.entry(float[].class, (context, value) -> appendArrayTo(context, (float[]) value)),
                Map.entry(double[].class, (context, value) -> appendArrayTo(context, (double[]) value)),
                Map.entry(Integer.class, (context, value) -> context.append(((Integer) value).intValue())),
                Map.entry(Long.class, (context, value) -> context.append(((Long) value).longValue())),
                Map.entry(Double.class, (context, value) -> context.append(((Double) value).doubleValue())),
                Map.entry(Float.class, (context, value) -> context.append(((Float) value).floatValue())),
                Map.entry(Short.class, (context, value) -> context.append(((Short) value).shortValue())),
                Map.entry(Byte.class, (context, value) -> context.append(((Byte) value).byteValue())),
                Map.entry(Boolean.class, (context, value) -> context.append(((Boolean) value).booleanValue())),
                Map.entry(Character.class, (context, value) -> context.append(((Character) value).charValue())),
                Map.entry(Class.class, (context, value) -> {
                    if (context.append("class ")) context.append(((Class<?>) value).getName());
                }));
        verifyNonCapturingRenderers(renderers);
        return renderers;
    }

    private static void verifyNonCapturingRenderers(Map<Class<?>, NonSealedTypeRenderer> renderers) {
        for (Map.Entry<Class<?>, NonSealedTypeRenderer> entry : renderers.entrySet()) {
            NonSealedTypeRenderer renderer = entry.getValue();
            for (var field : renderer.getClass().getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    throw new IllegalStateException("Captured renderer lambda is not allowed for: " + entry.getKey());
                }
            }
        }
    }

    static void appendArrayTo(StringBuilderWithContext context, boolean[] array) {
        if (!context.append('[')) return;
        int length = array.length;
        if (length > 0 && context.append(array[0])) {
            for (int i = 1; i < length; i++) {
                if (!context.prependSeparator() || !context.append(array[i])) break;
            }
        }
        context.append(']');
    }

    static void appendArrayTo(StringBuilderWithContext context, byte[] array) {
        if (!context.append('[')) return;
        int length = array.length;
        if (length > 0 && context.append(array[0])) {
            for (int i = 1; i < length; i++) {
                if (!context.prependSeparator() || !context.append(array[i])) break;
            }
        }
        context.append(']');
    }

    static void appendArrayTo(StringBuilderWithContext context, char[] array) {
        if (!context.append('[')) return;
        int length = array.length;
        if (length > 0 && context.append(array[0])) {
            for (int i = 1; i < length; i++) {
                if (!context.prependSeparator() || !context.append(array[i])) break;
            }
        }
        context.append(']');
    }

    static void appendArrayTo(StringBuilderWithContext context, short[] array) {
        if (!context.append('[')) return;
        int length = array.length;
        if (length > 0 && context.append(array[0])) {
            for (int i = 1; i < length; i++) {
                if (!context.prependSeparator() || !context.append(array[i])) break;
            }
        }
        context.append(']');
    }

    static void appendArrayTo(StringBuilderWithContext context, int[] array) {
        if (!context.append('[')) return;
        int length = array.length;
        if (length > 0 && context.append(array[0])) {
            for (int i = 1; i < length; i++) {
                if (!context.prependSeparator() || !context.append(array[i])) break;
            }
        }
        context.append(']');
    }

    static void appendArrayTo(StringBuilderWithContext context, long[] array) {
        if (!context.append('[')) return;
        int length = array.length;
        if (length > 0 && context.append(array[0])) {
            for (int i = 1; i < length; i++) {
                if (!context.prependSeparator() || !context.append(array[i])) break;
            }
        }
        context.append(']');
    }

    static void appendArrayTo(StringBuilderWithContext context, float[] array) {
        if (!context.append('[')) return;
        int length = array.length;
        if (length > 0 && context.append(array[0])) {
            for (int i = 1; i < length; i++) {
                if (!context.prependSeparator() || !context.append(array[i])) break;
            }
        }
        context.append(']');
    }

    static void appendArrayTo(StringBuilderWithContext context, double[] array) {
        if (!context.append('[')) return;
        int length = array.length;
        if (length > 0 && context.append(array[0])) {
            for (int i = 1; i < length; i++) {
                if (!context.prependSeparator() || !context.append(array[i])) break;
            }
        }
        context.append(']');
    }
}
