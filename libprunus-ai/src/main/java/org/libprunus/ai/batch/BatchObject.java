package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.RemoteFileId;
import org.libprunus.ai.protocol.BatchProtocol;

public final class BatchObject {

    private final OriginalBatchStage original;
    private final BatchObjectKind kind;
    private final String id;
    private final ObjectLocator locator;
    private final boolean cleanupOnly;

    BatchObject(
            OriginalBatchStage original,
            BatchObjectKind kind,
            String id,
            ObjectLocator locator,
            ConstructionBounds bounds) {
        this(original, kind, id, locator, bounds, false);
    }

    BatchObject(
            OriginalBatchStage original,
            BatchObjectKind kind,
            String id,
            ObjectLocator locator,
            ConstructionBounds bounds,
            boolean cleanupOnly) {
        this.original = require(original, "original", DEFAULT);
        this.kind = require(kind, "kind", DEFAULT);
        this.cleanupOnly = cleanupOnly;
        this.id = id;
        this.locator = require(locator, "locator", DEFAULT);
        ConstructionBounds.requireBounds(bounds).requireIdentifierText(id, "batch object id");
    }

    BatchProtocol.ExactObject exact(ConstructionBounds bounds) {
        var location = switch (locator) {
            case ObjectLocator.Immutable ignored -> new BatchProtocol.Locator.Immutable();
            case ObjectLocator.Versioned version ->
                new BatchProtocol.Locator.Versioned(version.version().text(), bounds);
        };
        return new BatchProtocol.ExactObject(new RemoteFileId(id, bounds), location);
    }

    boolean cleanupOnly() {
        return cleanupOnly;
    }

    public OriginalBatchStage original() {
        return original;
    }

    public BatchObjectKind kind() {
        return kind;
    }

    public String id() {
        return id;
    }

    public ObjectLocator locator() {
        return locator;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof BatchObject value
                && original.equals(value.original)
                && kind == value.kind
                && id.equals(value.id)
                && locator.equals(value.locator);
    }

    @Override
    public int hashCode() {
        int hash = 31 * original.hashCode() + kind.hashCode();
        return 31 * (31 * hash + id.hashCode()) + locator.hashCode();
    }
}
