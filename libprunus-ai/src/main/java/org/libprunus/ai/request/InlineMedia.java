package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.SHA256_BYTES;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

/** The supplied content hash is checked for width only. */
public final class InlineMedia {

    private static final String INVALID_CONTENT =
            "Inline media requires nonempty content and a " + SHA256_BYTES + "-byte SHA-256 digest";

    private final MediaType type;
    private final Bytes content;
    private final Bytes contentHash;

    private InlineMedia(Builder builder) {
        type = require(builder.type, "type", DEFAULT);
        content = require(builder.content, "content", DEFAULT);
        contentHash = require(builder.contentHash, "content hash", DEFAULT);
        DEFAULT.requireCondition(content.size() != 0, "inline media content", RefusalRule.NONEMPTY, INVALID_CONTENT);
        DEFAULT.requireSha256(contentHash, "inline media content hash", INVALID_CONTENT);
    }

    public static Builder builder() {
        return new Builder();
    }

    @NotApi
    public MediaType type() {
        return type;
    }

    @NotApi
    public Bytes content() {
        return content;
    }

    @NotApi
    public Bytes contentHash() {
        return contentHash;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof InlineMedia media
                && type.equals(media.type)
                && content.equals(media.content)
                && contentHash.equals(media.contentHash);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * type.hashCode() + content.hashCode()) + contentHash.hashCode();
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable MediaType type;
        private @Nullable Bytes content;
        private @Nullable Bytes contentHash;

        private Builder() {}

        public Builder type(MediaType value) {
            type = require(value, "type", DEFAULT);
            return this;
        }

        public Builder content(Bytes value) {
            content = require(value, "content", DEFAULT);
            return this;
        }

        public Builder contentHash(Bytes value) {
            contentHash = require(value, "content hash", DEFAULT);
            return this;
        }

        public InlineMedia build() {
            lifecycle.consume(DEFAULT, "inline media");
            return new InlineMedia(this);
        }
    }
}
