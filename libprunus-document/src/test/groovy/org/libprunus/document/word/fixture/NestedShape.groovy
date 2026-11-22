package org.libprunus.document.word.fixture

enum NestedShape {
    QUOTES {
        String markdown(int depth) {
            MarkdownShapes.quotes(depth)
        }
    },
    BULLET_LISTS {
        String markdown(int depth) {
            MarkdownShapes.bulletLists(depth)
        }
    },
    ORDERED_LISTS {
        String markdown(int depth) {
            MarkdownShapes.orderedLists(depth)
        }
    },
    QUOTES_AND_LISTS {
        String markdown(int depth) {
            MarkdownShapes.quotesAndLists(depth)
        }
    },
    LISTS_AND_QUOTES {
        String markdown(int depth) {
            MarkdownShapes.listsAndQuotes(depth)
        }
    }

    abstract String markdown(int depth)
}
