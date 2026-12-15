package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.usage.Dimension.CACHE_READ;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE;
import static org.libprunus.ai.usage.Dimension.OUTPUT;
import static org.libprunus.ai.usage.Dimension.REASONING;
import static org.libprunus.ai.usage.Dimension.SEARCH;
import static org.libprunus.ai.usage.Dimension.SEARCH_BLOCKS;
import static org.libprunus.ai.usage.Dimension.SEARCH_CONTENT_TOKENS;
import static org.libprunus.ai.usage.Dimension.TOTAL_INPUT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.usage.Dimension;
import org.libprunus.ai.usage.NormalizedUsage;
import org.libprunus.ai.usage.UsageNormalizer;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;

final class ResponsesUsage {
    enum SearchBilling {
        OFF,
        VERIFIED_PER_REQUEST,
        UNVERIFIED
    }

    private ResponsesUsage() {}

    static NormalizedUsage read(JsonObject response, SearchBilling billing) {
        var counts = UsageNormalizer.builder()
                .inputPartition(UsageNormalizer.InputPartition.TOTAL_INCLUDES_DISJOINT_CACHE)
                .writeContainer(UsageNormalizer.WriteContainer.NOT_APPLICABLE);
        var usage = member(response, "usage");
        var input = member(usage, "input_tokens_details");
        count(counts, TOTAL_INPUT, member(usage, "input_tokens"));
        count(counts, CACHE_READ, member(input, "cached_tokens"));
        count(counts, CACHE_WRITE, member(input, "cache_write_tokens"));
        count(counts, OUTPUT, member(usage, "output_tokens"));
        count(counts, REASONING, member(member(usage, "output_tokens_details"), "reasoning_tokens"));
        switch (billing) {
            case OFF -> {
                counts.notApplicable(SEARCH);
                counts.notApplicable(SEARCH_BLOCKS);
                counts.notApplicable(SEARCH_CONTENT_TOKENS);
            }
            case UNVERIFIED -> {}
            case VERIFIED_PER_REQUEST ->
                count(counts, SEARCH, member(member(member(response, "tool_usage"), "web_search"), "num_requests"));
        }
        return counts.build();
    }

    private static void count(UsageNormalizer.Builder counts, Dimension dimension, @Nullable JsonValue value) {
        if (value instanceof JsonNumber number) {
            counts.number(dimension, number.literal());
        } else if (value != null) {
            counts.nullCount(dimension);
        }
    }
}
