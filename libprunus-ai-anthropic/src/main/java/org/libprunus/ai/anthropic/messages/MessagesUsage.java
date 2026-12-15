package org.libprunus.ai.anthropic.messages;

import static org.libprunus.ai.anthropic.messages.MessagesJson.member;

import java.util.EnumMap;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.usage.Dimension;
import org.libprunus.ai.usage.NormalizedUsage;
import org.libprunus.ai.usage.UsageNormalizer;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;

final class MessagesUsage {
    private final EnumMap<Dimension, JsonValue> reported = new EnumMap<>(Dimension.class);
    private UsageNormalizer.WriteContainer shape = UsageNormalizer.WriteContainer.ABSENT;

    void update(@Nullable JsonValue usage) {
        copy(Dimension.ORDINARY_INPUT, member(usage, "input_tokens"));
        copy(Dimension.CACHE_READ, member(usage, "cache_read_input_tokens"));
        copy(Dimension.CACHE_WRITE, member(usage, "cache_creation_input_tokens"));
        copy(Dimension.OUTPUT, member(usage, "output_tokens"));
        copy(Dimension.REASONING, member(member(usage, "output_tokens_details"), "thinking_tokens"));
        copy(Dimension.SEARCH, member(member(usage, "server_tool_use"), "web_search_requests"));
        var writes = member(usage, "cache_creation");
        if (writes != null) {
            shape = switch (writes) {
                case JsonObject ignored -> UsageNormalizer.WriteContainer.OBJECT;
                case JsonNull ignored -> UsageNormalizer.WriteContainer.NULL;
                default -> UsageNormalizer.WriteContainer.NON_OBJECT;
            };
            copy(Dimension.CACHE_WRITE_FIVE_MINUTES, member(writes, "ephemeral_5m_input_tokens"));
            copy(Dimension.CACHE_WRITE_ONE_HOUR, member(writes, "ephemeral_1h_input_tokens"));
        }
    }

    private void copy(Dimension dimension, @Nullable JsonValue value) {
        if (value != null) {
            reported.put(dimension, value);
        }
    }

    NormalizedUsage normalized() {
        var usage = UsageNormalizer.builder()
                .inputPartition(UsageNormalizer.InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE)
                .writeContainer(shape);
        reported.forEach((dimension, value) -> {
            if (value instanceof JsonNumber number) {
                usage.number(dimension, number.literal());
            } else {
                usage.nullCount(dimension);
            }
        });
        return usage.build();
    }
}
