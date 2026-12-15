package org.libprunus.core.log.runtime;

import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;

/**
 * Platform threads retain a bounded pool of contexts. Virtual threads bypass it to limit per-thread memory.
 * Release discards oversized builders and prevents duplicate slots for the same context or backing builder.
 */
@NotApi
public final class StringBuilderPool {

    private static final int MAX_POOL_DEPTH = 8;
    private static final int DEFAULT_MAX_CAPACITY = 8192;
    private static final int INITIAL_CAPACITY = 512;
    private static final String EMPTY_OCCUPIED_SLOT_MESSAGE = "Pool slots below the cursor must be occupied.";

    private static final class PoolState {
        int cursor = 0;
        final @Nullable StringBuilderWithContext[] items = new StringBuilderWithContext[MAX_POOL_DEPTH];
    }

    private static final ThreadLocal<PoolState> POOL = ThreadLocal.withInitial(PoolState::new);

    public static StringBuilderWithContext acquire() {
        int maxMessageLength = LogRuntime.getGlobalMaxMessageLength();
        if (Thread.currentThread().isVirtual()) {
            StringBuilderWithContext item = new StringBuilderWithContext(new StringBuilder(INITIAL_CAPACITY));
            item.reset(maxMessageLength);
            return item;
        }
        PoolState state = POOL.get();
        if (state.cursor > 0) {
            int top = state.cursor - 1;
            StringBuilderWithContext item = state.items[top];
            if (item == null) {
                throw new IllegalStateException(EMPTY_OCCUPIED_SLOT_MESSAGE);
            }
            state.cursor = top;
            state.items[top] = null;
            item.reset(maxMessageLength);
            return item;
        }
        StringBuilderWithContext item = new StringBuilderWithContext(new StringBuilder(INITIAL_CAPACITY));
        item.reset(maxMessageLength);
        return item;
    }

    public static StringBuilderWithContext acquireWithPrefix(String prefix) {
        StringBuilderWithContext item = acquire();
        item.append(prefix);
        return item;
    }

    public static void release(@Nullable StringBuilderWithContext item) {
        if (Thread.currentThread().isVirtual() || item == null) {
            return;
        }
        StringBuilder builder = item.builder;
        int dynamicMaxCapacity = Math.max(DEFAULT_MAX_CAPACITY, LogRuntime.getGlobalMaxMessageLength() * 2);
        if (builder.capacity() > dynamicMaxCapacity) {
            return;
        }
        PoolState state = POOL.get();
        item.reset(0);
        if (state.cursor < MAX_POOL_DEPTH) {
            for (int i = 0; i < state.cursor; i++) {
                StringBuilderWithContext pooled = state.items[i];
                if (pooled == null) {
                    throw new IllegalStateException(EMPTY_OCCUPIED_SLOT_MESSAGE);
                }
                if (pooled == item || pooled.builder == builder) {
                    return;
                }
            }
            state.items[state.cursor++] = item;
        }
    }

    private StringBuilderPool() {
        throw new UnsupportedOperationException();
    }
}
