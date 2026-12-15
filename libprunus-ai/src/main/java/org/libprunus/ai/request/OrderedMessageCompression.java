package org.libprunus.ai.request;

import java.util.List;

@FunctionalInterface
public interface OrderedMessageCompression<T> {

    CompressionResult<T> compress(OrderedMessages<T> messages, CompressionBudget budget);

    default String implementation() {
        return getClass().getName();
    }

    static <T> OrderedMessageCompression<T> none() {
        return new OrderedMessageCompression<>() {
            private final CompressionResult<T> result = new CompressionResult.Unchanged<>();

            @Override
            public String implementation() {
                return "none";
            }

            @Override
            public CompressionResult<T> compress(OrderedMessages<T> messages, CompressionBudget budget) {
                return result;
            }
        };
    }

    record OrderedMessages<T>(List<T> items) {
        public OrderedMessages {
            items = List.copyOf(items);
        }
    }

    enum Unit {
        TOKENS,
        UTF8_BYTES
    }

    record CompressionBudget(Unit unit, long available) {}

    sealed interface CompressionResult<T> {
        record Unchanged<T>() implements CompressionResult<T> {}

        record Compressed<T>(OrderedMessages<T> messages) implements CompressionResult<T> {}
    }
}
