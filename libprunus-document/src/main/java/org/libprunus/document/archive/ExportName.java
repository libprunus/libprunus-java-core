package org.libprunus.document.archive;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

public final class ExportName {
    private final String stem;
    private final String suffix;

    private ExportName(Builder builder) {
        stem = Objects.requireNonNull(builder.stem, "stem");
        suffix = Objects.requireNonNull(builder.suffix, "suffix");
    }

    public static Builder builder() {
        return new Builder();
    }

    String stem() {
        return stem;
    }

    String suffix() {
        return suffix;
    }

    public static final class Builder {
        private @Nullable String stem;
        private @Nullable String suffix;

        private Builder() {}

        public Builder stem(String stem) {
            this.stem = stem;
            return this;
        }

        public Builder suffix(String suffix) {
            this.suffix = suffix;
            return this;
        }

        public ExportName build() {
            return new ExportName(this);
        }
    }
}
