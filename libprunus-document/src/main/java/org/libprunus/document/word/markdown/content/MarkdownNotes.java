package org.libprunus.document.word.markdown.content;

sealed interface MarkdownNotes {
    /** Word cannot hold a footnote inside a footnote, so a reference met there is written as its source text. */
    record Inside() implements MarkdownNotes {}

    record Available(MarkdownFootnotes footnotes) implements MarkdownNotes {}
}
