package org.libprunus.document.word.body;

import org.libprunus.document.word.inspection.WordRejection;

public sealed interface WordBodyReading {
    record Read(String text) implements WordBodyReading {}

    record Rejected(WordRejection reason) implements WordBodyReading {}

    record Refused(WordBodyRefusal reason) implements WordBodyReading {}

    record StructureLimit(WordBodyStructureLimit limit) implements WordBodyReading {}

    record OutputLimit() implements WordBodyReading {}

    record Cancelled() implements WordBodyReading {}
}
