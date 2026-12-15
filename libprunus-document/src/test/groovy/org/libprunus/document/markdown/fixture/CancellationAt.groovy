package org.libprunus.document.markdown.fixture

import java.util.function.BooleanSupplier
import org.libprunus.document.markdown.MarkdownBudget

enum CancellationAt {
    SOURCE_ADMISSION,
    COMMONMARK_PARSE,
    SYNTAX_TREE,
    FOOTNOTE_REFERENCES

    BooleanSupplier signal(RecordingMemberWork work) {
        return switch (this) {
            case SOURCE_ADMISSION -> { true } as BooleanSupplier
            case COMMONMARK_PARSE -> { work.total(MarkdownBudget.Work.TABLE_CELLS) > 0 } as BooleanSupplier
            case SYNTAX_TREE -> { inScan('inspect') } as BooleanSupplier
            case FOOTNOTE_REFERENCES -> { inScan('countReferences') } as BooleanSupplier
        }
    }

    private static boolean inScan(String method) {
        StackWalker.getInstance().walk { frames ->
            frames.anyMatch { it.className == 'org.libprunus.document.markdown.MarkdownScan' && it.methodName == method }
        }
    }
}
