package org.libprunus.ai.openai.reranking;

import static org.libprunus.ai.openai.reranking.RerankingResponse.next;
import static org.libprunus.ai.openai.reranking.RerankingResponse.skip;
import static org.libprunus.ai.usage.Dimension.TOTAL_INPUT;

import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.usage.Dimension;
import org.libprunus.ai.usage.NormalizedUsage;
import org.libprunus.ai.usage.Quantity;
import org.libprunus.ai.usage.UsageCheck;
import org.libprunus.ai.usage.UsageIssue;
import org.libprunus.ai.usage.UsageNormalizer;
import org.libprunus.ai.usage.WriteTierShape;
import org.libprunus.json.JsonCursor;
import org.libprunus.json.JsonToken;

final class RerankingUsage {

    private static final Set<Dimension> INAPPLICABLE = Set.of(
            Dimension.OUTPUT,
            Dimension.REASONING,
            Dimension.SEARCH,
            Dimension.SEARCH_BLOCKS,
            Dimension.SEARCH_CONTENT_TOKENS);
    private final ConstructionBounds bounds;
    private @Nullable String prompt;
    private @Nullable String total;
    private @Nullable RefusalRule fault;

    RerankingUsage(ConstructionBounds bounds) {
        this.bounds = bounds;
    }

    void read(JsonCursor cursor) {
        if (cursor.token() != JsonToken.START_OBJECT) {
            if (cursor.token() != JsonToken.NULL) {
                fault = RefusalRule.CONTAINER_FORMAT;
            }
            skip(cursor);
            return;
        }
        while (next(cursor) != JsonToken.END_OBJECT) {
            String member = cursor.text();
            next(cursor);
            switch (member) {
                case "prompt_tokens" -> prompt = count(cursor);
                case "total_tokens" -> total = count(cursor);
                default -> {}
            }
            skip(cursor);
        }
    }

    private @Nullable String count(JsonCursor cursor) {
        if (cursor.token() == JsonToken.NULL) {
            return null;
        }
        if (cursor.token() != JsonToken.NUMBER) {
            fault = RefusalRule.FORMAT;
            return null;
        }
        String lexeme = cursor.text();
        if (lexeme.length() > bounds.usageLexemeLength()) {
            fault = RefusalRule.UTF16_LENGTH_LIMIT;
            return null;
        }
        return lexeme;
    }

    NormalizedUsage normalize() {
        if (fault != null) {
            return invalid(UsageIssue.COUNT_INVALID, fault);
        }
        var primary = normalized(prompt);
        if (total == null || total.equals(prompt) || !primary.checks().isEmpty()) {
            return primary;
        }
        var alias = normalized(total);
        if (!alias.checks().isEmpty()) {
            return alias;
        }
        if (prompt != null && !primary.quantity(TOTAL_INPUT).equals(alias.quantity(TOTAL_INPUT))) {
            return invalid(UsageIssue.USAGE_PARTITION_CONFLICT, RefusalRule.CONFLICT);
        }
        return primary;
    }

    private NormalizedUsage normalized(@Nullable String reported) {
        var builder = UsageNormalizer.builder(bounds)
                .inputPartition(UsageNormalizer.InputPartition.UNVERIFIED)
                .writeContainer(UsageNormalizer.WriteContainer.ABSENT);
        INAPPLICABLE.forEach(builder::notApplicable);
        if (reported != null) {
            builder.number(TOTAL_INPUT, reported);
        }
        return builder.build();
    }

    private static NormalizedUsage invalid(UsageIssue issue, RefusalRule rule) {
        RuleRefusal.record(rule, "reranking token count");
        var builder = NormalizedUsage.builder()
                .writeTierShape(WriteTierShape.ABSENT)
                .check(new UsageCheck(issue, Set.of(TOTAL_INPUT)));
        INAPPLICABLE.forEach(dimension -> builder.quantity(dimension, new Quantity.NotApplicable()));
        return builder.build();
    }
}
