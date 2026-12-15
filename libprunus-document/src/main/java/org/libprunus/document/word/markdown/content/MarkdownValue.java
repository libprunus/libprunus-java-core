package org.libprunus.document.word.markdown.content;

import org.libprunus.document.word.value.WordValueRefusal;

public sealed interface MarkdownValue {
    record Parsed(ParsedMarkdown markdown) implements MarkdownValue {}

    record SourceLimited() implements MarkdownValue {}

    record Cancelled() implements MarkdownValue {}

    record Refused(WordValueRefusal reason) implements MarkdownValue {}
}
