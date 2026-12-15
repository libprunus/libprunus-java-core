package org.libprunus.document.word.markdown.fixture

final class MarkdownShapes {
    private MarkdownShapes() {}

    static String quotes(int depth) {
        '> ' * depth + 'item0'
    }

    static String bulletLists(int depth) {
        (0..<depth).collect { int level -> '  ' * level + "- item${level}" }.join('\n')
    }

    static String orderedLists(int depth) {
        (0..<depth).collect { int level -> '   ' * level + "1. item${level}" }.join('\n')
    }

    static List<String> texts(int depth) {
        (0..<depth).collect { int level -> "item${level}".toString() }
    }

    static String quotesAndLists(int depth) {
        (0..<depth).collect { int level -> level % 2 == 0 ? '> ' : '- ' }.join('') + 'item0'
    }

    static String listsAndQuotes(int depth) {
        (0..<depth).collect { int level -> level % 2 == 0 ? '- ' : '> ' }.join('') + 'item0'
    }
}
