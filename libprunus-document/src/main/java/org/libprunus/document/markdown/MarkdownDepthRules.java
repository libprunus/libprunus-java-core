package org.libprunus.document.markdown;

final class MarkdownDepthRules {
    sealed interface BlockStart permits Container, Leaf {}

    enum Container implements BlockStart {
        QUOTE,
        LIST,
        LIST_ITEM,
        FOOTNOTE
    }

    enum Leaf implements BlockStart {
        NONE,
        PARAGRAPH,
        ATX_HEADING,
        SETEXT_HEADING,
        FENCE,
        HTML,
        THEMATIC_BREAK,
        INDENTED_CODE,
        TABLE
    }

    private MarkdownDepthRules() {}
}
