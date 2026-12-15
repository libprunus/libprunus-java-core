package org.libprunus.document.word.structure.fixture

import org.libprunus.document.word.structure.WordLocation
import org.libprunus.document.word.structure.WordStory

final class Locations {
    private Locations() {}

    static WordLocation body(int paragraph) {
        new WordLocation(WordStory.BODY, 1, paragraph)
    }

    static WordLocation at(WordStory story, int storyNumber, int paragraph) {
        new WordLocation(story, storyNumber, paragraph)
    }
}
