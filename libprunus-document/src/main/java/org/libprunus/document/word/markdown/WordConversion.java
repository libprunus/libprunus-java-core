package org.libprunus.document.word.markdown;

import org.libprunus.document.word.value.WordValueRefusal;

public sealed interface WordConversion {
    record Converted() implements WordConversion {}

    record ExpansionLimit() implements WordConversion {}

    record Cancelled() implements WordConversion {}

    record Unconverted(WordValueRefusal reason) implements WordConversion {}
}
