package org.libprunus.document.word.template;

sealed interface WordPreparation {
    record Ready(PreparedWord prepared) implements WordPreparation {}

    record Refused(WordFill.Failure failure) implements WordPreparation {}

    record Limited(
            WordPreparationAllowance.Counter counter,
            WordPreparationAllowance.Bound bound,
            java.util.Optional<org.libprunus.document.word.structure.WordLocation> repeat)
            implements WordPreparation {
        Limited(WordPreparationAllowance.Counter counter, WordPreparationAllowance.Bound bound) {
            this(counter, bound, java.util.Optional.empty());
        }
    }
}
