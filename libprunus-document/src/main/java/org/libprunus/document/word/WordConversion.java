package org.libprunus.document.word;

public sealed interface WordConversion {
    record Converted() implements WordConversion {}

    record Unconverted(WordValueRefusal reason) implements WordConversion {}
}
