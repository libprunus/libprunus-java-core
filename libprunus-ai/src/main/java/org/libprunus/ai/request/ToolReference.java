package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.core.bytes.Bytes;

public final class ToolReference {

    private final String name;
    private final Bytes contentHash;

    public ToolReference(String name, Bytes contentHash) {
        this(name, contentHash, PROFILE);
    }

    public ToolReference(String name, Bytes contentHash, ConstructionBounds bounds) {
        requireBounds(bounds);
        bounds.requireIdentifierText(name, "tool name");
        DEFAULT.requireSha256(require(contentHash, "tool content hash", DEFAULT), "tool content hash");
        this.name = name;
        this.contentHash = contentHash;
    }

    public String name() {
        return name;
    }

    public Bytes contentHash() {
        return contentHash;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ToolReference value && name.equals(value.name) && contentHash.equals(value.contentHash);
    }

    @Override
    public int hashCode() {
        return 31 * name.hashCode() + contentHash.hashCode();
    }

    @Override
    public String toString() {
        return "ToolReference[name=" + name + ", contentHash=" + contentHash + "]";
    }
}
