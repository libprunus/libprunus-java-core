package org.libprunus.document.word.structure.fixture

import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.structure.WordStory

enum NoteKind {
    FOOTNOTE(WordStory.FOOTNOTE, 'word/footnotes.xml') {
        WordTemplateBuilder add(WordTemplateBuilder builder, String... paragraphs) {
            builder.footnote(paragraphs)
        }
    },
    ENDNOTE(WordStory.ENDNOTE, 'word/endnotes.xml') {
        WordTemplateBuilder add(WordTemplateBuilder builder, String... paragraphs) {
            builder.endnote(paragraphs)
        }
    },
    COMMENT(WordStory.COMMENT, 'word/comments.xml') {
        WordTemplateBuilder add(WordTemplateBuilder builder, String... paragraphs) {
            builder.comment(paragraphs)
        }
    }

    final WordStory story
    final String entryName

    NoteKind(WordStory story, String entryName) {
        this.story = story
        this.entryName = entryName
    }

    abstract WordTemplateBuilder add(WordTemplateBuilder builder, String... paragraphs)

    byte[] template(List<List<String>> notes) {
        WordTemplateBuilder builder = WordTemplateBuilder.template().paragraph('Body {{who}}')
        if (this != COMMENT) builder.noteSeparators()
        notes.each { List<String> paragraphs -> add(builder, *paragraphs) }
        builder.build()
    }
}
