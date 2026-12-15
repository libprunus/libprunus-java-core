package org.libprunus.ai.client.fixture;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

public enum PeerMethod {
    GET("GET"),
    POST("POST"),
    DELETE("DELETE");

    private static final Map<String, PeerMethod> BY_WIRE_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(method -> method.wireName, Function.identity()));

    private final String wireName;

    PeerMethod(String wireName) {
        this.wireName = wireName;
    }

    /** The method for a received request line's method token; null when it is none of the scripted methods. */
    static @Nullable PeerMethod ofWire(String wireName) {
        return BY_WIRE_NAME.get(wireName);
    }
}
