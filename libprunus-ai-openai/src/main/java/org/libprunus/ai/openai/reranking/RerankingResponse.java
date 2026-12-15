package org.libprunus.ai.openai.reranking;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Comparator;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.outcome.Answer;
import org.libprunus.ai.outcome.ExecutedAnswer;
import org.libprunus.ai.outcome.OutputProblem;
import org.libprunus.ai.outcome.RankedDocument;
import org.libprunus.ai.usage.NormalizedUsage;
import org.libprunus.ai.wire.JsonRecordReader.ProjectionFailure;
import org.libprunus.json.JsonCursor;
import org.libprunus.json.JsonToken;

final class RerankingResponse {

    private static final Comparator<RankedDocument> ORDER =
            Comparator.comparing(RankedDocument::score).reversed().thenComparingInt(RankedDocument::index);

    private final RerankingRequest.Prepared prepared;
    private final RerankingUsage usage;
    private final RankedDocument[] ranks;
    private int filled;

    private RerankingResponse(RerankingRequest.Prepared prepared, int recordBytes) {
        this.prepared = prepared;
        usage = new RerankingUsage(prepared.projection().bounds());
        ranks = new RankedDocument[prepared.inputCount() <= recordBytes ? prepared.inputCount() : 0];
    }

    static RerankingResponse read(JsonCursor cursor, RerankingRequest.Prepared prepared, int recordBytes) {
        if (next(cursor) != JsonToken.START_OBJECT) {
            throw new ProjectionFailure();
        }
        var response = new RerankingResponse(prepared, recordBytes);
        boolean list = false;
        boolean model = false;
        boolean results = false;
        while (next(cursor) != JsonToken.END_OBJECT) {
            String member = cursor.text();
            JsonToken value = next(cursor);
            switch (member) {
                case "object" -> list = value == JsonToken.STRING && "list".equals(cursor.text());
                case "model" ->
                    model = value == JsonToken.STRING
                            && prepared.projection().model().equals(cursor.text());
                case "results" -> {
                    if (value != JsonToken.START_ARRAY) {
                        throw new ProjectionFailure();
                    }
                    response.readRanks(cursor);
                    results = true;
                    continue;
                }
                case "usage" -> {
                    response.usage.read(cursor);
                    continue;
                }
                case "error" -> {
                    if (value != JsonToken.NULL) {
                        throw new ProjectionFailure();
                    }
                }
                default -> {}
            }
            skip(cursor);
        }
        if (!list || !model || !results) {
            throw new ProjectionFailure();
        }
        return response;
    }

    private void readRanks(JsonCursor cursor) {
        while (next(cursor) != JsonToken.END_ARRAY) {
            if (filled < 0 || filled == ranks.length || cursor.token() != JsonToken.START_OBJECT) {
                filled = -1;
                skip(cursor);
                continue;
            }
            int index = -1;
            BigDecimal score = null;
            while (next(cursor) != JsonToken.END_OBJECT) {
                String member = cursor.text();
                JsonToken value = next(cursor);
                if (value == JsonToken.NUMBER) {
                    switch (member) {
                        case "index" -> index = index(cursor.text());
                        case "relevance_score" -> score = decimal(cursor.text());
                        default -> {}
                    }
                }
                skip(cursor);
            }
            if (index < 0 || index >= ranks.length || ranks[index] != null || score == null) {
                filled = -1;
            } else {
                ranks[index] = new RankedDocument(index, score);
                filled++;
            }
        }
    }

    private static int index(String lexeme) {
        try {
            return Integer.parseInt(lexeme);
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    private static @Nullable BigDecimal decimal(String lexeme) {
        try {
            int exponentMarker = Math.max(lexeme.indexOf('e'), lexeme.indexOf('E'));
            if (exponentMarker >= 0) {
                // BigDecimal checks the resulting scale, which can fit even when the exponent does not.
                Integer.parseInt(lexeme, exponentMarker + 1, lexeme.length(), 10);
            }
            return new BigDecimal(lexeme);
        } catch (NumberFormatException unrepresentable) {
            return null;
        }
    }

    ExecutedAnswer answer() {
        if (filled != prepared.inputCount()) {
            return RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "reranking permutation",
                    new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID));
        }
        Arrays.sort(ranks, ORDER);
        var selected = Arrays.asList(ranks).subList(0, prepared.resultLimit());
        return new ExecutedAnswer.Candidate(
                new Answer.Ranking(selected, prepared.projection().bounds()));
    }

    NormalizedUsage usage() {
        return usage.normalize();
    }

    static JsonToken next(JsonCursor cursor) {
        if (!cursor.next()) {
            throw new ProjectionFailure();
        }
        return cursor.token();
    }

    static void skip(JsonCursor cursor) {
        if (!cursor.skipValue()) {
            throw new ProjectionFailure();
        }
    }
}
