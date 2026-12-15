package org.libprunus.document.word.structure.content;

import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFtnEdn;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STFtnEdn;

final class WordNotes {
    private WordNotes() {}

    // An absent type reads as null, not as the normal type the format means by it.
    static boolean isUserNote(CTFtnEdn note) {
        STFtnEdn.Enum type = note.getType();
        return type == null || type == STFtnEdn.NORMAL;
    }
}
