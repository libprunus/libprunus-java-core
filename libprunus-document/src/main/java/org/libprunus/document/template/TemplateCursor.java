package org.libprunus.document.template;

final class TemplateCursor {
    private final String text;
    private int index;
    private int line = 1;
    private int lineStart;

    TemplateCursor(String text) {
        this.text = text;
    }

    // Offsets must be asked for in ascending order; the cursor never moves back.
    TemplatePosition at(int offset) {
        while (index < offset) {
            int breakLength = TemplateLines.breakLength(text, index);
            if (breakLength > 0) {
                line++;
                index += breakLength;
                lineStart = index;
            } else {
                index++;
            }
        }
        return new TemplatePosition(line, offset - lineStart + 1);
    }
}
