package org.libprunus.document.markdown.fixture

import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal

enum MarkdownBudgetCase {
    SOURCE_CHARACTERS('maximumSourceCharacters', MarkdownRefusal.SOURCE_LIMIT),
    TOTAL_CHARACTERS('maximumTotalCharacters', MarkdownRefusal.SOURCE_LIMIT),
    NESTING('maximumNesting', MarkdownRefusal.NESTING_LIMIT),
    NODES('maximumNodes', MarkdownRefusal.NODE_LIMIT),
    TABLE_CELLS('maximumTableCells', MarkdownRefusal.TABLE_LIMIT)

    static final String MARKER = 'private-markdown'
    static final String LINK = '[' + MARKER + '](https://example.invalid/private-link)'
    static final String TABLE = 'a|b\n-|-\nx|y'

    private final String setter
    final MarkdownRefusal refusal

    MarkdownBudgetCase(String setter, MarkdownRefusal refusal) {
        this.setter = setter
        this.refusal = refusal
    }

    String markdown() {
        switch (this) {
            case NESTING: return '> > ' + LINK
            case TABLE_CELLS: return LINK + '\n\n' + TABLE
            default: return LINK
        }
    }

    MarkdownLimits limits(boolean fits) {
        int exact = switch (this) {
            case SOURCE_CHARACTERS, TOTAL_CHARACTERS -> LINK.length()
            case NESTING -> 2
            case NODES -> 4
            case TABLE_CELLS -> 6
        }
        MarkdownLimits.builder()."$setter"(fits ? exact : exact - 1).build()
    }

    String parseMessage() {
        String stage = switch (this) {
            case SOURCE_CHARACTERS, TOTAL_CHARACTERS -> 'SOURCE_ADMISSION'
            case NESTING -> 'DEPTH_PREFLIGHT'
            case NODES -> 'SYNTAX_TREE'
            case TABLE_CELLS -> 'TABLE_PREFLIGHT'
        }
        MarkdownRefusal rule = this == TOTAL_CHARACTERS ? MarkdownRefusal.TOTAL_CHARACTERS : refusal
        "Markdown refused: rule=${rule.name()} stage=$stage"
    }
}
