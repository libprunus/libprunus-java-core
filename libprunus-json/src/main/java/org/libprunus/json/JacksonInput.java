package org.libprunus.json;

import tools.jackson.core.JsonParser;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.core.json.JsonFactory;

final class JacksonInput {

    private JacksonInput() {}

    static StreamReadConstraints constraints(JsonLimits limits) {
        int utf16Units = limits.maximumUtf16Units();
        return StreamReadConstraints.builder()
                .maxNestingDepth(limits.jacksonNestingDepth())
                .maxDocumentLength(utf16Units)
                .maxTokenCount(utf16Units + 1L)
                .maxNumberLength(Math.toIntExact(limits.maxWrittenCodePoints()))
                .maxStringLength(utf16Units)
                .maxNameLength(utf16Units)
                .build();
    }

    static JsonParser open(Utf8Reader reader, JsonLimits limits) {
        return JsonFactory.builder()
                .streamReadConstraints(constraints(limits))
                .disable(StreamReadFeature.AUTO_CLOSE_SOURCE)
                .disable(TokenStreamFactory.Feature.CANONICALIZE_PROPERTY_NAMES)
                .build()
                .createParser(ObjectReadContext.empty(), reader);
    }
}
