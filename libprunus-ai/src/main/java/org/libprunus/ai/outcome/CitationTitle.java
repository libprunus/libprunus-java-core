package org.libprunus.ai.outcome;

public record CitationTitle(String text) {

    public CitationTitle {
        ReportedText.require(text, "citation title");
    }
}
