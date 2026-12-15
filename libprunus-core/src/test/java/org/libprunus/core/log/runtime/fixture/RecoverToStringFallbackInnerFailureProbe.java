package org.libprunus.core.log.runtime.fixture;

import java.lang.reflect.Field;
import org.libprunus.core.log.runtime.StringBuilderPool;
import org.libprunus.core.log.runtime.StringBuilderWithContext;

/** Corrupts the builder count by reflection to distinguish error propagation from fallback logging. */
public final class RecoverToStringFallbackInnerFailureProbe {

    private RecoverToStringFallbackInnerFailureProbe() {
        throw new UnsupportedOperationException();
    }

    public static void main(String[] args) throws Throwable {
        if (args.length == 0) {
            System.out.println("PROBE_FAILED_NO_MODE");
            System.exit(1);
            return;
        }
        String mode = args[0];
        switch (mode) {
            case "inner-non-stack-overflow-error" -> runInnerNonStackOverflowError();
            case "inner-non-error-throwable" -> runInnerNonErrorThrowable();
            default -> {
                System.out.println("PROBE_FAILED_UNKNOWN_MODE_" + mode);
                System.exit(1);
            }
        }
    }

    private static void runInnerNonStackOverflowError() throws Exception {
        StringBuilderWithContext context = StringBuilderPool.acquire();
        StringBuilder backing = readBuilder(context);
        backing.append("seed");
        setCount(backing, Integer.MAX_VALUE);

        RuntimeException original = new RuntimeException("upstream-render-failed");
        try {
            StringBuilderWithContext.recoverToStringFallback("probe", context, original);
            System.out.println("INNER_NON_STACK_OVERFLOW_ERROR_FAILED_NO_THROW");
            System.exit(1);
        } catch (OutOfMemoryError caught) {
            // The VM may disable suppression on preallocated errors, so this observation is diagnostic only.
            boolean originalSuppressed = false;
            for (Throwable s : caught.getSuppressed()) {
                if (s == original) {
                    originalSuppressed = true;
                    break;
                }
            }
            System.out.println("INNER_NON_STACK_OVERFLOW_ERROR_OK");
            System.out.println("ERROR_TYPE=" + caught.getClass().getName());
            System.out.println("ORIGINAL_SUPPRESSED=" + originalSuppressed);
        } catch (Throwable other) {
            System.out.println("INNER_NON_STACK_OVERFLOW_ERROR_FAILED_TYPE_"
                    + other.getClass().getName());
            System.exit(1);
        }
    }

    private static void runInnerNonErrorThrowable() throws Exception {
        StringBuilderWithContext context = StringBuilderPool.acquire();
        StringBuilder backing = readBuilder(context);
        backing.append("seed");
        setCount(backing, -1);

        RuntimeException original = new RuntimeException("upstream-render-failed");
        Throwable releaseLeak = null;
        String fallback = null;
        try {
            fallback = StringBuilderWithContext.recoverToStringFallback("probe", context, original);
        } catch (ArrayIndexOutOfBoundsException releaseIndexFailure) {
            // A negative count can also break the pool reset after recovery.
            releaseLeak = releaseIndexFailure;
        } catch (Throwable unexpected) {
            System.out.println("INNER_NON_ERROR_THROWABLE_FAILED_TYPE_"
                    + unexpected.getClass().getName());
            unexpected.printStackTrace(System.out);
            System.exit(1);
            return;
        }

        // The caller checks the failure marker in the merged output stream.
        System.out.println("INNER_NON_ERROR_THROWABLE_OK");
        System.out.println("INNER_CATCH_BRANCH_RAN=" + (releaseLeak != null || fallback != null));
        System.out.println("RELEASE_INDEX_FAILURE_OBSERVED=" + (releaseLeak != null));
        if (fallback != null) {
            System.out.println("FALLBACK_IS_EMPTY=" + "".equals(fallback));
        }
    }

    private static StringBuilder readBuilder(StringBuilderWithContext context) throws Exception {
        Field builderField = StringBuilderWithContext.class.getDeclaredField("builder");
        builderField.setAccessible(true);
        return (StringBuilder) builderField.get(context);
    }

    private static void setCount(StringBuilder builder, int newCount) throws Exception {
        Class<?> abstractStringBuilder = StringBuilder.class.getSuperclass();
        Field countField = abstractStringBuilder.getDeclaredField("count");
        countField.setAccessible(true);
        countField.setInt(builder, newCount);
    }
}
