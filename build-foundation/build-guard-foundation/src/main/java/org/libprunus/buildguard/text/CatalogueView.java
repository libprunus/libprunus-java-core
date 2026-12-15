package org.libprunus.buildguard.text;

import com.ibm.icu.text.MessagePattern;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JsonToken;

public record CatalogueView(List<Message> messages) {
    public record Part(MessagePattern.Part.Type kind, String value, int start, int end) {}

    public record Message(String key, String pattern, int offset, List<Part> parts) {}

    static CatalogueView parse(String text, ConfigurationView configuration) {
        var messages = new ArrayList<Message>();
        if (configuration.entries().getFirst().kind() != JsonToken.START_OBJECT) {
            throw new IllegalArgumentException("Expected a catalogue object");
        }
        for (var entry : configuration.entries()) {
            switch (entry.kind()) {
                case PROPERTY_NAME, START_OBJECT, END_OBJECT -> {}
                case VALUE_STRING -> {
                    var pattern = new MessagePattern(entry.value());
                    var parts = new ArrayList<Part>(pattern.countParts());
                    int[] offsets = stringOffsets(text, entry);
                    for (int i = 0; i < pattern.countParts(); i++) {
                        var part = pattern.getPart(i);
                        parts.add(new Part(
                                part.getType(),
                                pattern.getSubstring(part),
                                offsets[part.getIndex()],
                                offsets[part.getLimit()]));
                    }
                    messages.add(new Message(entry.pointer(), entry.value(), entry.offset(), List.copyOf(parts)));
                }
                default -> throw new IllegalArgumentException("Invalid catalogue entry " + entry.pointer());
            }
        }
        return new CatalogueView(List.copyOf(messages));
    }

    private static int[] stringOffsets(String text, ConfigurationView.Entry entry) {
        int cursor = entry.offset() + 1;
        int[] offsets = new int[entry.value().length() + 1];
        for (int i = 0; i < entry.value().length(); i++) {
            offsets[i] = cursor;
            if (text.charAt(cursor++) == '\\') {
                cursor += text.charAt(cursor) == 'u' ? 5 : 1;
            }
        }
        offsets[offsets.length - 1] = cursor;
        if (text.charAt(cursor) != '"') {
            throw new IllegalArgumentException("Unmapped catalogue message " + entry.pointer());
        }
        return offsets;
    }
}
