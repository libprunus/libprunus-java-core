package org.libprunus.buildguard.text;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JsonToken;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;

public record ConfigurationView(List<Entry> entries) {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    public record Entry(JsonToken kind, String pointer, String value, int offset) {}

    static ConfigurationView parse(String text) {
        var entries = new ArrayList<Entry>();
        try (var parser = JSON.createParser(text)) {
            for (var token = parser.nextToken(); token != null; token = parser.nextToken()) {
                var pointer = parser.streamReadContext().pathAsPointer().toString();
                if (!entries.isEmpty() && pointer.isEmpty() && (token.isStructStart() || token.isScalarValue())) {
                    throw new IllegalArgumentException("Multiple configuration roots");
                }
                entries.add(new Entry(
                        token,
                        pointer,
                        parser.getString(),
                        Math.toIntExact(parser.currentTokenLocation().getCharOffset())));
            }
        }
        if (entries.isEmpty()) {
            throw new IllegalArgumentException("Empty configuration");
        }
        return new ConfigurationView(List.copyOf(entries));
    }
}
