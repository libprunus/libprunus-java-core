package org.libprunus.document.template;

import java.util.List;

final class TemplateRenderer {
    private TemplateRenderer() {}

    static String render(List<TemplateNode> nodes, TemplateValues values) {
        StringBuilder output = new StringBuilder();
        emit(nodes, values, output);
        return output.toString();
    }

    static boolean fits(List<TemplateNode> nodes, TemplateValues values, long maximumOutputBytes) {
        return remainingAfter(nodes, values, maximumOutputBytes) >= 0;
    }

    private static long remainingAfter(List<TemplateNode> nodes, TemplateValues values, long remaining) {
        long left = remaining;
        for (TemplateNode node : nodes) {
            left = switch (node) {
                case TemplateNode.Literal literal -> left - boundedUtf8Length(literal.text(), left);
                case TemplateNode.Field field ->
                    left - boundedUtf8Length(rawText(field.name(), values.value(field.name())), left);
                case TemplateNode.Repeat repeat -> {
                    long inItems = left;
                    for (TemplateValues item : itemsOf(repeat.name(), values.value(repeat.name()))) {
                        inItems = remainingAfter(repeat.body(), item, inItems);
                        if (inItems < 0) {
                            break;
                        }
                    }
                    yield inItems;
                }
            };
            if (left < 0) {
                return left;
            }
        }
        return left;
    }

    // A lone surrogate counts three bytes, no less than any encoder writes in its place.
    private static long boundedUtf8Length(String text, long budget) {
        long length = 0;
        for (int index = 0; index < text.length() && length <= budget; index++) {
            char character = text.charAt(index);
            if (character < 0x80) {
                length++;
            } else if (character < 0x800) {
                length += 2;
            } else if (Character.isHighSurrogate(character)
                    && index + 1 < text.length()
                    && Character.isLowSurrogate(text.charAt(index + 1))) {
                length += 4;
                index++;
            } else {
                length += 3;
            }
        }
        return length;
    }

    private static void emit(List<TemplateNode> nodes, TemplateValues values, StringBuilder output) {
        for (TemplateNode node : nodes) {
            switch (node) {
                case TemplateNode.Literal literal -> output.append(literal.text());
                case TemplateNode.Field field -> output.append(rawText(field.name(), values.value(field.name())));
                case TemplateNode.Repeat repeat -> {
                    for (TemplateValues item : itemsOf(repeat.name(), values.value(repeat.name()))) {
                        emit(repeat.body(), item, output);
                    }
                }
            }
        }
    }

    private static String rawText(String name, TemplateValue value) {
        return switch (value) {
            case TemplateValue.Text text -> text.text();
            case TemplateValue.Markdown markdown -> markdown.markdown();
            case TemplateValue.Part _ -> throw new IllegalArgumentException("A part is not text: " + name);
        };
    }

    private static List<TemplateValues> itemsOf(String name, TemplateValue value) {
        return switch (value) {
            case TemplateValue.Part part -> part.items();
            case TemplateValue.Text _ -> throw new IllegalArgumentException("Text is not a part: " + name);
            case TemplateValue.Markdown _ -> throw new IllegalArgumentException("Text is not a part: " + name);
        };
    }
}
