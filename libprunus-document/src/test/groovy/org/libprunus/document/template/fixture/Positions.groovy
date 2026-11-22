package org.libprunus.document.template.fixture

import org.libprunus.document.template.TemplatePosition

final class Positions {
    private Positions() {}

    static TemplatePosition at(int line, int column) {
        new TemplatePosition(line, column)
    }
}
