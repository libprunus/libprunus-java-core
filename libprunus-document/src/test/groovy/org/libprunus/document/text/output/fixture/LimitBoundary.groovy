package org.libprunus.document.text.output.fixture

import org.libprunus.document.text.output.TextFill

enum LimitBoundary {
    AT_LIMIT(0) {
        TextFill expected(String filledText) {
            new TextFill.Filled(filledText)
        }
    },
    LIMIT_ONE_BYTE_SHORT(-1) {
        TextFill expected(String filledText) {
            new TextFill.TooLarge()
        }
    }

    final int offset

    LimitBoundary(int offset) {
        this.offset = offset
    }

    abstract TextFill expected(String filledText)
}
