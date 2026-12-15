package org.libprunus.document.markdown.fixture

enum NestedShape {
    QUOTES {
        String markdown(int depth) {
            '> ' * depth + 'item0'
        }
    },
    BULLET_LISTS {
        String markdown(int depth) {
            (0..<depth).collect { int level -> '  ' * level + "- item${level}" }.join('\n')
        }
    },
    ORDERED_LISTS {
        String markdown(int depth) {
            (0..<depth).collect { int level -> '   ' * level + "1. item${level}" }.join('\n')
        }
    },
    QUOTES_AND_LISTS {
        String markdown(int depth) {
            (0..<depth).collect { int level -> level % 2 == 0 ? '> ' : '- ' }.join('') + 'item0'
        }
    },
    LISTS_AND_QUOTES {
        String markdown(int depth) {
            (0..<depth).collect { int level -> level % 2 == 0 ? '- ' : '> ' }.join('') + 'item0'
        }
    }

    abstract String markdown(int depth)

    static String footnoteDefinitions(int depth) {
        return (1..depth).collect { "[^${it}]: " }.join('') + 'leaf'
    }
}
