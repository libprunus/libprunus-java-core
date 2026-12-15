package org.libprunus.ai.request;

import java.util.List;
import org.libprunus.ai.wire.Header;

public record RequestAnnotation(List<Header> headers, List<NamedValue> fields) {
    public static final RequestAnnotation EMPTY = new RequestAnnotation(List.of(), List.of());

    public RequestAnnotation {
        headers = List.copyOf(headers);
        fields = List.copyOf(fields);
    }

    @Override
    public String toString() {
        return "RequestAnnotation";
    }
}
