package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.MAXIMUM_TEXT_UTF16_UNITS;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.isPositive;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;

public final class Reranking implements ModelInput {

    private final String query;
    private final List<String> documents;
    private final int resultLimit;

    public Reranking(String query, List<String> documents, int resultLimit) {
        this(query, documents, resultLimit, PROFILE);
    }

    public Reranking(String query, List<String> documents, int resultLimit, ConstructionBounds bounds) {
        requireBounds(bounds);
        require(documents, "reranking documents", DEFAULT, PLURAL);
        int count = documents.size();
        requireItemCount(count, "reranking candidates", bounds.items(), ITEM_COUNT);
        BuilderLifecycle.require(count != 0, "at least one reranking document", DEFAULT);
        if (!isPositive(resultLimit) || resultLimit > count) {
            throw RuleRefusal.refused(
                    RefusalRule.POSITIVE,
                    "reranking result limit",
                    new IllegalArgumentException(
                            "Reranking result limit must be positive and within the document count"));
        }
        RequestText.requireWireText(query, MAXIMUM_TEXT_UTF16_UNITS);
        for (String text : documents) {
            RequestText.requireWireText(text, MAXIMUM_TEXT_UTF16_UNITS);
        }
        documents = List.copyOf(documents);
        this.query = query;
        this.documents = documents;
        this.resultLimit = resultLimit;
    }

    @NotApi
    public String query() {
        return query;
    }

    @NotApi
    public List<String> documents() {
        return documents;
    }

    @NotApi
    public int resultLimit() {
        return resultLimit;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof Reranking value
                && query.equals(value.query)
                && documents.equals(value.documents)
                && resultLimit == value.resultLimit;
    }

    @Override
    public int hashCode() {
        return 31 * (31 * query.hashCode() + documents.hashCode()) + resultLimit;
    }

    @Override
    public String toString() {
        return "Reranking[documentCount=" + documents.size() + "]";
    }
}
