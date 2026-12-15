package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.core.annotation.NotApi;

public final class Embedding implements ModelInput {

    private final List<String> inputs;
    private final Optional<Integer> requestedDimension;

    public Embedding(List<String> inputs, Optional<Integer> requestedDimension) {
        this(inputs, requestedDimension, PROFILE);
    }

    public Embedding(List<String> inputs, Optional<Integer> requestedDimension, ConstructionBounds bounds) {
        requireBounds(bounds);
        require(inputs, "embedding inputs", DEFAULT, PLURAL);
        requireItemCount(inputs.size(), "embedding inputs", bounds.items(), ITEM_COUNT);
        BuilderLifecycle.require(!inputs.isEmpty(), "at least one embedding input", DEFAULT);
        require(requestedDimension, "embedding dimension option", DEFAULT);
        if (requestedDimension.isPresent()) {
            DEFAULT.requirePositive(requestedDimension.get(), "requested embedding dimension");
        }
        for (String text : inputs) {
            RequestText.requireUtf8WireText(text, bounds.manifestUtf8Bytes());
        }
        inputs = List.copyOf(inputs);
        this.inputs = inputs;
        this.requestedDimension = requestedDimension;
    }

    @NotApi
    public List<String> inputs() {
        return inputs;
    }

    @NotApi
    public Optional<Integer> requestedDimension() {
        return requestedDimension;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof Embedding value
                && inputs.equals(value.inputs)
                && requestedDimension.equals(value.requestedDimension);
    }

    @Override
    public int hashCode() {
        return 31 * inputs.hashCode() + requestedDimension.hashCode();
    }

    @Override
    public String toString() {
        return "Embedding[inputCount=" + inputs.size() + "]";
    }
}
