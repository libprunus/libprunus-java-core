package org.libprunus.document.word.markdown.content;

import org.openxmlformats.schemas.wordprocessingml.x2006.main.STStyleType;

enum MarkdownStyle {
    TASK_MARKER("Task Marker", STStyleType.CHARACTER),
    QUOTE("Quote", STStyleType.PARAGRAPH),
    CODE_CHARACTER("HTML Code", STStyleType.CHARACTER),
    CODE_PARAGRAPH("HTML Preformatted", STStyleType.PARAGRAPH),
    LIST_PARAGRAPH("List Paragraph", STStyleType.PARAGRAPH),
    TABLE_HEADER("Table Header", STStyleType.PARAGRAPH),
    TABLE("Table Grid", STStyleType.TABLE),
    HYPERLINK("Hyperlink", STStyleType.CHARACTER),
    FOOTNOTE_REFERENCE("footnote reference", STStyleType.CHARACTER),
    FOOTNOTE_TEXT("footnote text", STStyleType.PARAGRAPH);

    private final String styleName;

    final STStyleType.Enum type;

    MarkdownStyle(String styleName, STStyleType.Enum type) {
        this.styleName = styleName;
        this.type = type;
    }

    String styleName() {
        return styleName;
    }
}
