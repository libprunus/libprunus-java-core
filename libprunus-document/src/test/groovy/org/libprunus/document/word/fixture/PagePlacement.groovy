package org.libprunus.document.word.fixture

import org.libprunus.document.word.WordStory

enum PagePlacement {
    HEADER {
        WordTemplateBuilder add(WordTemplateBuilder builder, int section, PageKind kind, Object... runs) {
            builder.header(section, kind, runs)
        }

        WordStory story(PageKind kind) {
            kind.headerStory
        }

        List<List<String>> texts(WordReadback readback) {
            readback.headers
        }
    },
    FOOTER {
        WordTemplateBuilder add(WordTemplateBuilder builder, int section, PageKind kind, Object... runs) {
            builder.footer(section, kind, runs)
        }

        WordStory story(PageKind kind) {
            kind.footerStory
        }

        List<List<String>> texts(WordReadback readback) {
            readback.footers
        }
    }

    abstract WordTemplateBuilder add(WordTemplateBuilder builder, int section, PageKind kind, Object... runs)

    abstract WordStory story(PageKind kind)

    abstract List<List<String>> texts(WordReadback readback)
}
