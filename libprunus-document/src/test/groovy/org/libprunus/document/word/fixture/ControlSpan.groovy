package org.libprunus.document.word.fixture

enum ControlSpan {
    START_IN_CONTROL {
        byte[] build() {
            ContentControlTemplates.startInControl()
        }
    },
    END_IN_CONTROL {
        byte[] build() {
            ContentControlTemplates.endInControl()
        }
    }

    abstract byte[] build()
}
