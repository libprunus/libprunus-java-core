package org.libprunus.document.markdown;

enum MarkdownInlineContext {
    PARAGRAPH(Host.BODY, Label.OUTSIDE),
    PARAGRAPH_LABEL(Host.BODY, Label.INSIDE),
    PARAGRAPH_EXPOSED_LABEL(Host.BODY, Label.EXPOSED),
    SINGLE_LINE(Host.BODY_SINGLE_LINE, Label.OUTSIDE),
    SINGLE_LINE_LABEL(Host.BODY_SINGLE_LINE, Label.INSIDE),
    SINGLE_LINE_EXPOSED_LABEL(Host.BODY_SINGLE_LINE, Label.EXPOSED),
    DEFINITION(Host.DEFINITION, Label.OUTSIDE),
    DEFINITION_LABEL(Host.DEFINITION, Label.INSIDE),
    DEFINITION_EXPOSED_LABEL(Host.DEFINITION, Label.EXPOSED),
    SINGLE_LINE_DEFINITION(Host.DEFINITION_SINGLE_LINE, Label.OUTSIDE),
    SINGLE_LINE_DEFINITION_LABEL(Host.DEFINITION_SINGLE_LINE, Label.INSIDE),
    SINGLE_LINE_DEFINITION_EXPOSED_LABEL(Host.DEFINITION_SINGLE_LINE, Label.EXPOSED);

    private final Host host;
    private final Label label;

    MarkdownInlineContext(Host host, Label label) {
        this.host = host;
        this.label = label;
    }

    MarkdownInlineContext singleLine() {
        return switch (this) {
            case PARAGRAPH, SINGLE_LINE -> SINGLE_LINE;
            case PARAGRAPH_LABEL, SINGLE_LINE_LABEL -> SINGLE_LINE_LABEL;
            case PARAGRAPH_EXPOSED_LABEL, SINGLE_LINE_EXPOSED_LABEL -> SINGLE_LINE_EXPOSED_LABEL;
            case DEFINITION, SINGLE_LINE_DEFINITION -> SINGLE_LINE_DEFINITION;
            case DEFINITION_LABEL, SINGLE_LINE_DEFINITION_LABEL -> SINGLE_LINE_DEFINITION_LABEL;
            case DEFINITION_EXPOSED_LABEL, SINGLE_LINE_DEFINITION_EXPOSED_LABEL -> SINGLE_LINE_DEFINITION_EXPOSED_LABEL;
        };
    }

    MarkdownInlineContext label() {
        return switch (host) {
            case BODY -> PARAGRAPH_LABEL;
            case BODY_SINGLE_LINE -> SINGLE_LINE_LABEL;
            case DEFINITION -> DEFINITION_LABEL;
            case DEFINITION_SINGLE_LINE -> SINGLE_LINE_DEFINITION_LABEL;
        };
    }

    MarkdownInlineContext exposedLabel() {
        if (insideLabel()) {
            return this;
        }
        return switch (host) {
            case BODY -> PARAGRAPH_EXPOSED_LABEL;
            case BODY_SINGLE_LINE -> SINGLE_LINE_EXPOSED_LABEL;
            case DEFINITION -> DEFINITION_EXPOSED_LABEL;
            case DEFINITION_SINGLE_LINE -> SINGLE_LINE_DEFINITION_EXPOSED_LABEL;
        };
    }

    boolean insideLabel() {
        return label == Label.INSIDE;
    }

    boolean hasExposedLabel() {
        return label == Label.EXPOSED;
    }

    boolean isSingleLine() {
        return host == Host.BODY_SINGLE_LINE || host == Host.DEFINITION_SINGLE_LINE;
    }

    boolean inDefinition() {
        return host == Host.DEFINITION || host == Host.DEFINITION_SINGLE_LINE;
    }

    private enum Host {
        BODY,
        BODY_SINGLE_LINE,
        DEFINITION,
        DEFINITION_SINGLE_LINE
    }

    private enum Label {
        OUTSIDE,
        INSIDE,
        EXPOSED
    }
}
