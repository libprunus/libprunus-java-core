package org.libprunus.document.archive;

public final class ArchiveName {
    private final String text;
    private final String comparisonKey;

    private ArchiveName(String text, String comparisonKey) {
        this.text = text;
        this.comparisonKey = comparisonKey;
    }

    static ArchiveName withComparisonKey(String text, String comparisonKey) {
        return new ArchiveName(text, comparisonKey);
    }

    public String text() {
        return text;
    }

    String comparisonKey() {
        return comparisonKey;
    }
}
