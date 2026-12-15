package org.libprunus.core.bytes;

import org.slf4j.LoggerFactory;

final class ByteStorage {

    enum Rule {
        BYTE_LIMIT,
        BYTE_LIMIT_CONFIGURATION,
        SOURCE_RANGE,
        BUILDER_SEALED
    }

    enum Operation {
        COPY_OF("copyOf"),
        WITH_CAPACITY_HINT("withCapacityHint"),
        APPEND("append"),
        SIZE("size"),
        SEAL("seal");

        private final String label;

        Operation(String label) {
            this.label = label;
        }
    }

    private static final int MAXIMUM_ARRAY_LENGTH = Integer.MAX_VALUE - 8;

    private ByteStorage() {}

    static boolean supportsMaximumBytes(int maximumBytes) {
        return maximumBytes >= 0 && maximumBytes <= MAXIMUM_ARRAY_LENGTH;
    }

    static void refuse(Class<?> owner, Rule rule, Operation operation) {
        LoggerFactory.getLogger(owner)
                .debug("byte storage refused: rule={} operation={}", rule.name(), operation.label);
    }
}
