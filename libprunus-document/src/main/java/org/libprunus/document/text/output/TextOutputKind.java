package org.libprunus.document.text.output;

public enum TextOutputKind {
    PLAIN_TEXT,
    /** Report sections use Markdown source for layout even when the final document is Word. */
    MARKDOWN_SOURCE
}
