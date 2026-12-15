package org.libprunus.ai.client;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.protocol.InputTokenCounting;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.Header;
import org.libprunus.core.bytes.Bytes;

/** Local result of preparing the registered input-token count for a frozen call. */
public sealed interface InputTokenCountPreparation {
    final class Prepared implements InputTokenCountPreparation {
        private final FrozenRequest original;
        private final Function<ReceptionLimits, InputTokenCounting.Reader> readerFactory;
        private final List<Field> headers;

        Prepared(FrozenRequest original, Function<ReceptionLimits, InputTokenCounting.Reader> readerFactory) {
            this.original = original;
            this.readerFactory = readerFactory;
            headers = original.headers().stream().map(Field::new).toList();
        }

        public String method() {
            return original.method().name();
        }

        public String path() {
            return original.path();
        }

        public List<Field> headers() {
            return headers;
        }

        public Bytes body() {
            return original.body();
        }

        FrozenRequest original() {
            return original;
        }

        InputTokenCounting.Reader openCountReader(ReceptionLimits limits) {
            return readerFactory.apply(limits);
        }

        @Override
        public String toString() {
            return "Prepared";
        }
    }

    final class Field {
        private final Header header;

        private Field(Header header) {
            this.header = header;
        }

        public String name() {
            return header.name();
        }

        public String value() {
            return header.value();
        }

        @Override
        public String toString() {
            return "Field";
        }
    }

    record Refused(PreparationProblem problem) implements InputTokenCountPreparation {
        public Refused {
            Objects.requireNonNull(problem);
        }
    }
}
