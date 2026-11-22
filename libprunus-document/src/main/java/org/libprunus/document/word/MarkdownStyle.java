package org.libprunus.document.word;

enum MarkdownStyle {
    QUOTE("Quote"),
    CODE_CHARACTER("HTML Code"),
    CODE_PARAGRAPH("HTML Preformatted"),
    LIST_PARAGRAPH("List Paragraph"),
    TABLE("Table Grid"),
    HYPERLINK("Hyperlink"),
    FOOTNOTE_REFERENCE("footnote reference"),
    FOOTNOTE_TEXT("footnote text");

    private final String styleName;

    MarkdownStyle(String styleName) {
        this.styleName = styleName;
    }

    String styleName() {
        return styleName;
    }
}
