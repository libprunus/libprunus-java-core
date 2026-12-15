package org.libprunus.document.text.output;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.libprunus.core.text.Utf8;

final class TemplateUtf8 implements Consumer<String> {
    interface Emission {
        void append(Consumer<String> fragments);
    }

    record Size(int bytes, int characters) {
        String render(Emission emission, BooleanSupplier stop) {
            StringBuilder result = new StringBuilder(characters);
            emission.append(fragment -> {
                TextMarkdownValues.checkActive(stop);
                result.append(fragment);
            });
            TextMarkdownValues.checkActive(stop);
            return result.toString();
        }
    }

    private final Utf8.Counter counter;
    private int characters;

    private TemplateUtf8(int limit) {
        counter = new Utf8.Counter(limit);
    }

    static Size measure(Emission emission, int limit) {
        var measurement = new TemplateUtf8(limit);
        emission.append(measurement);
        if (!measurement.counter.endsOnScalar()) {
            throw TextMarkdownValues.Failure.refused(new TextFill.InvalidUnicode());
        }
        return new Size(measurement.counter.bytes(), measurement.characters);
    }

    @Override
    public void accept(String fragment) {
        Utf8.Refused refusal = counter.spend(fragment, 0, fragment.length());
        if (refusal != null) {
            throw TextMarkdownValues.Failure.refused(
                    switch (refusal) {
                        case MALFORMED_UTF16 -> new TextFill.InvalidUnicode();
                        case BYTE_LIMIT_EXCEEDED -> new TextFill.TooLarge();
                    });
        }
        characters += fragment.length();
    }
}
