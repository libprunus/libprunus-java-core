package org.libprunus.document.markdown;

import static org.libprunus.document.markdown.MarkdownDepthSyntax.ASCII_PUNCTUATION;
import static org.libprunus.document.markdown.MarkdownDepthSyntax.skipRegexSpace;

import java.util.function.Consumer;

final class MarkdownDepthReferences {
    private static final int LABEL_LIMIT = 999;
    private static final int DESTINATION_PARENTHESIS_LIMIT = 32;

    private enum Phase {
        ORDINARY_TEXT(references -> {}, references -> {}),
        DEFINITION(MarkdownDepthReferences::startDefinition, references -> references.phase = ORDINARY_TEXT),
        LABEL(MarkdownDepthReferences::scanLabel, references -> references.addLabelLength(1)),
        DESTINATION(MarkdownDepthReferences::scanDestination, references -> references.phase = ORDINARY_TEXT),
        OPTIONAL_TITLE(MarkdownDepthReferences::startTitle, MarkdownDepthReferences::reset),
        TITLE(MarkdownDepthReferences::scanTitle, references -> {});

        private final Consumer<MarkdownDepthReferences> scan;
        private final Consumer<MarkdownDepthReferences> finishVirtualLine;

        Phase(Consumer<MarkdownDepthReferences> scan, Consumer<MarkdownDepthReferences> finishVirtualLine) {
            this.scan = scan;
            this.finishVirtualLine = finishVirtualLine;
        }
    }

    private final MarkdownDepthSyntax syntax;
    private Phase phase = Phase.DEFINITION;
    private boolean labelHasContent;
    private int labelLength;
    private char titleEnd;
    private int position;
    private int end;
    private boolean committed;

    MarkdownDepthReferences(MarkdownDepthSyntax syntax) {
        this.syntax = syntax;
    }

    void reset() {
        phase = Phase.DEFINITION;
    }

    boolean ordinaryText() {
        return phase == Phase.ORDINARY_TEXT;
    }

    boolean addLine() {
        Phase current = phase;
        if (current == Phase.ORDINARY_TEXT) {
            return false;
        }

        committed = false;
        position = syntax.contentStart();
        end = syntax.end;
        int virtualSpaces = syntax.virtualSpaces();

        if (virtualSpaces > 0) {
            if (current == Phase.LABEL) {
                addLabelLength(virtualSpaces);
            }
            if (position == end) {
                current.finishVirtualLine.accept(this);
            }
        }

        while (position < end && phase != Phase.ORDINARY_TEXT) {
            phase.scan.accept(this);
        }
        return committed;
    }

    private void startDefinition() {
        skipWhitespace();
        if (position == end || syntax.readUnit(position) != '[') {
            phase = Phase.ORDINARY_TEXT;
            return;
        }
        position++;
        phase = Phase.LABEL;
        labelHasContent = false;
        labelLength = position == end ? 1 : 0;
    }

    private void scanLabel() {
        while (position < end) {
            char unit = syntax.readUnit(position++);
            switch (unit) {
                case '[' -> {
                    phase = Phase.ORDINARY_TEXT;
                    return;
                }
                case ']' -> {
                    if (position == end
                            || syntax.readUnit(position) != ':'
                            || labelLength > LABEL_LIMIT
                            || !labelHasContent) {
                        phase = Phase.ORDINARY_TEXT;
                    } else {
                        position++;
                        phase = Phase.DESTINATION;
                        skipWhitespace();
                    }
                    return;
                }
                default -> {
                    int beforeEscape = position;
                    if (unit == '\\') {
                        skipEscapedPunctuation();
                    }
                    addLabelLength(1 + position - beforeEscape);
                    labelHasContent |= unit > ' ';
                }
            }
        }
        addLabelLength(1);
    }

    private void scanDestination() {
        skipWhitespace();
        if (position == end) {
            phase = Phase.ORDINARY_TEXT;
            return;
        }

        boolean valid;
        if (syntax.readUnit(position) == '<') {
            position++;
            valid = enclosedDestination();
        } else {
            valid = bareDestination();
        }
        if (!valid) {
            phase = Phase.ORDINARY_TEXT;
            return;
        }

        int afterDestination = position;
        skipWhitespace();
        if (position == end) {
            committed = true;
        } else if (position == afterDestination) {
            phase = Phase.ORDINARY_TEXT;
            return;
        }
        phase = Phase.OPTIONAL_TITLE;
    }

    private boolean enclosedDestination() {
        while (position < end) {
            switch (syntax.readUnit(position++)) {
                case '\\' -> skipEscapedPunctuation();
                case '<' -> {
                    return false;
                }
                case '>' -> {
                    return true;
                }
                default -> {}
            }
        }
        return false;
    }

    private boolean bareDestination() {
        int start = position;
        int parentheses = 0;
        while (position < end) {
            char unit = syntax.readUnit(position);
            if (unit == ' ' || Character.isISOControl(unit)) {
                return position > start && parentheses == 0;
            }
            if (unit == ')' && parentheses == 0) {
                return true;
            }
            position++;
            switch (unit) {
                case '(' -> {
                    if (++parentheses > DESTINATION_PARENTHESIS_LIMIT) {
                        return false;
                    }
                }
                case ')' -> parentheses--;
                case '\\' -> skipEscapedPunctuation();
                default -> {}
            }
        }
        return parentheses == 0;
    }

    private void startTitle() {
        skipWhitespace();
        if (position == end) {
            phase = Phase.DEFINITION;
            return;
        }

        titleEnd = switch (syntax.readUnit(position)) {
            case '\'' -> '\'';
            case '"' -> '"';
            case '(' -> ')';
            default -> 0;
        };
        if (titleEnd == 0) {
            phase = Phase.DEFINITION;
        } else {
            position++;
            phase = Phase.TITLE;
        }
    }

    private void scanTitle() {
        while (position < end) {
            char unit = syntax.readUnit(position++);
            if (unit == '\\') {
                skipEscapedPunctuation();
            } else if (unit == titleEnd) {
                skipWhitespace();
                if (position == end) {
                    committed = true;
                    phase = Phase.DEFINITION;
                } else {
                    phase = Phase.ORDINARY_TEXT;
                }
                return;
            } else if (titleEnd == ')' && unit == '(') {
                phase = Phase.ORDINARY_TEXT;
                return;
            }
        }
    }

    private void skipWhitespace() {
        position = skipRegexSpace(syntax.source(), position, end);
    }

    private void skipEscapedPunctuation() {
        if (position < end && ASCII_PUNCTUATION.indexOf(syntax.readUnit(position)) >= 0) {
            position++;
        }
    }

    private void addLabelLength(int units) {
        labelLength = Math.min(LABEL_LIMIT + 1, labelLength + units);
    }
}
