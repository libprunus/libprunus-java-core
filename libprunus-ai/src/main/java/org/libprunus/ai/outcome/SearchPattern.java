package org.libprunus.ai.outcome;

public record SearchPattern(String text) {

    public SearchPattern {
        ReportedText.require(text, "search pattern");
    }
}
