package org.libprunus.document.word.structure.content

import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFtnEdn
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STFtnEdn
import spock.lang.Specification

class WordNotesSpec extends Specification {

    def 'a note without a type and a note of the normal type are user notes and every other type is not'() {
        given:
        CTFtnEdn note = CTFtnEdn.Factory.newInstance()
        if (type != null) {
            note.setType(type)
        }

        expect:
        WordNotes.isUserNote(note) == expected

        where:
        type                               || expected
        null                               || true
        STFtnEdn.NORMAL                    || true
        STFtnEdn.SEPARATOR                 || false
        STFtnEdn.CONTINUATION_SEPARATOR    || false
        STFtnEdn.CONTINUATION_NOTICE       || false
    }
}
