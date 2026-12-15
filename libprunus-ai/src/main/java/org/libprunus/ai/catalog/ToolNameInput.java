package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.TEXT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.requireText;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.core.bytes.Bytes;

public final class ToolNameInput {

    private final String reference;
    private final Bytes contentHash;

    public ToolNameInput(String reference, Bytes contentHash) {
        this(reference, contentHash, PROFILE);
    }

    public ToolNameInput(String reference, Bytes contentHash, ConstructionBounds bounds) {
        requireBounds(bounds);
        String subject = "tool name reference";
        requireText(require(reference, subject, DEFAULT), bounds.identifierLength(), subject, TEXT);
        String hashSubject = "tool content hash";
        DEFAULT.requireSha256(require(contentHash, hashSubject, DEFAULT), hashSubject);
        this.reference = reference;
        this.contentHash = contentHash;
    }

    String reference() {
        return reference;
    }

    Bytes contentHash() {
        return contentHash;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ToolNameInput input
                && reference.equals(input.reference)
                && contentHash.equals(input.contentHash);
    }

    @Override
    public int hashCode() {
        return 31 * reference.hashCode() + contentHash.hashCode();
    }
}
