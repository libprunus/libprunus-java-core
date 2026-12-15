package org.libprunus.ai.client;

import static org.libprunus.ai.construction.Validation.OBSERVATION;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.observation.PreviewObserver;
import org.libprunus.ai.observation.PreviewScanner;

public final class PreviewOptions {

    private final PreviewObserver observer;
    private final @Nullable PreviewScanner scanner;

    private PreviewOptions(Builder builder) {
        observer = builder.observer;
        scanner = builder.scanner;
    }

    public static Builder builder(PreviewObserver observer) {
        BuilderLifecycle.require(observer, "preview observer", OBSERVATION);
        return new Builder(observer);
    }

    PreviewObserver observer() {
        return observer;
    }

    @Nullable
    PreviewScanner scanner() {
        return scanner;
    }

    public static final class Builder {

        private final PreviewObserver observer;
        private @Nullable PreviewScanner scanner;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder(PreviewObserver observer) {
            this.observer = observer;
        }

        public Builder scanner(PreviewScanner scanner) {
            BuilderLifecycle.require(scanner, "preview scanner", OBSERVATION);
            this.scanner = scanner;
            return this;
        }

        public PreviewOptions build() {
            lifecycle.consume(OBSERVATION, "preview options");
            return new PreviewOptions(this);
        }
    }
}
