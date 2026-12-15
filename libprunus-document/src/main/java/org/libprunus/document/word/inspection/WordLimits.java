package org.libprunus.document.word.inspection;

import java.util.Objects;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.document.DocumentRefusal;
import org.libprunus.document.DocumentRefusal.Stage;
import org.libprunus.document.rendering.MarkdownLimits;
import org.libprunus.document.rendering.RenderingBudgets;
import org.libprunus.document.text.preparation.TextPreparationAllowance;
import org.libprunus.file.FileInspectionLimits;
import org.xml.sax.SAXException;
import org.xml.sax.SAXNotRecognizedException;

public final class WordLimits {
    private static final int WORD_XML_DEPTH_CAP = FileInspectionLimits.DEFAULT_OFFICE_XML_DEPTH;
    private static final long MAXIMUM_EXPANSION_UTF8_BYTES = 64L * 1024 * 1024;

    @NotApi
    public static final long DEFAULT_XML_NODES = 2_097_152;

    @NotApi
    public static final int DEFAULT_XML_DEPTH = resolveWordXmlDepth();

    private final org.libprunus.document.link.LinkDecision links;
    private final long maximumTemplateBytes;
    private final int maximumMarkers;
    private final int maximumNesting;
    private final int maximumValueCharacters;
    private final int maximumItems;
    private final long maximumExpansionUnits;
    private final long maximumExpandedBytes;
    private final int maximumPackageEntries;
    private final int maximumOfficeXmlDepth;
    private final MarkdownLimits effectiveMarkdownLimits;

    private WordLimits(Builder builder) {
        if (builder.maximumTemplateBytes < 1
                || builder.maximumExpandedBytes < 1
                || builder.maximumPackageEntries < 1
                || builder.maximumNesting < 1
                || builder.maximumValueCharacters < 1
                || builder.maximumExpansionUnits < 1
                || builder.maximumItems < 1) {
            throw new IllegalArgumentException("Word limits must be positive");
        }
        if (builder.maximumMarkers < 0) {
            throw new IllegalArgumentException("Negative Word marker limit");
        }
        maximumMarkers = builder.maximumMarkers;
        links = builder.links;
        this.maximumTemplateBytes = builder.maximumTemplateBytes;
        this.maximumNesting = builder.maximumNesting;
        this.maximumValueCharacters = builder.maximumValueCharacters;
        this.maximumItems = builder.maximumItems;
        maximumExpansionUnits = builder.maximumExpansionUnits;
        var markdownLimits = builder.markdownLimits;
        effectiveMarkdownLimits = markdownLimits == null
                ? MarkdownLimits.inheritingNesting(maximumNesting)
                        .maximumSourceCharacters(Math.min(maximumValueCharacters, MarkdownLimits.SOURCE_CHARACTERS))
                        .maximumTableCells(Math.min(maximumValueCharacters, MarkdownLimits.TABLE_CELLS))
                        .build()
                : markdownLimits;
        maximumExpandedBytes = builder.maximumExpandedBytes;
        maximumPackageEntries = builder.maximumPackageEntries;
        maximumOfficeXmlDepth = builder.maximumOfficeXmlDepth;
    }

    private static int resolveWordXmlDepth() {
        try {
            SAXParser parser = SAXParserFactory.newInstance().newSAXParser();
            try {
                int parserDepth = Integer.parseInt(String.valueOf(parser.getProperty("jdk.xml.maxElementDepth")));
                return parserDepth > 0 ? Math.min(parserDepth, WORD_XML_DEPTH_CAP) : WORD_XML_DEPTH_CAP;
            } catch (SAXNotRecognizedException unrecognized) {
                return WORD_XML_DEPTH_CAP;
            }
        } catch (ParserConfigurationException | SAXException | NumberFormatException failure) {
            throw new IllegalStateException("Cannot determine the Word XML parser's maximum element depth", failure);
        }
    }

    public org.libprunus.document.link.LinkDecision links() {
        return links;
    }

    public static Builder builder() {
        return new Builder();
    }

    @NotApi
    public long maximumTemplateBytes() {
        return maximumTemplateBytes;
    }

    public int maximumMarkers() {
        return maximumMarkers;
    }

    public int maximumNesting() {
        return maximumNesting;
    }

    public int maximumValueCharacters() {
        return maximumValueCharacters;
    }

    @NotApi
    public boolean allowsValue(String value) {
        if (value.length() <= maximumValueCharacters) return true;
        DocumentRefusal.VALUE_CHARACTERS.log(Stage.WORD_MARKDOWN_VALUE);
        return false;
    }

    @NotApi
    public int maximumItems() {
        return maximumItems;
    }

    @NotApi
    public long maximumExpandedBytes() {
        return maximumExpandedBytes;
    }

    @NotApi
    public long maximumExpansionUnits() {
        return maximumExpansionUnits;
    }

    @NotApi
    public long maximumExpansionUtf8Bytes() {
        return MAXIMUM_EXPANSION_UTF8_BYTES;
    }

    @NotApi
    public int maximumPackageEntries() {
        return maximumPackageEntries;
    }

    @NotApi
    public int maximumOfficeXmlDepth() {
        return maximumOfficeXmlDepth;
    }

    @NotApi
    public MarkdownLimits effectiveMarkdownLimits() {
        return effectiveMarkdownLimits;
    }

    public static final class Builder {
        private org.libprunus.document.link.LinkDecision links = org.libprunus.document.link.LinkDecision.ALLOW;
        private long maximumTemplateBytes;
        private long maximumExpandedBytes;
        private int maximumPackageEntries;
        private int maximumMarkers = RenderingBudgets.DEFAULT.markers();
        private int maximumNesting;
        private int maximumValueCharacters;
        private int maximumItems;
        private long maximumExpansionUnits = TextPreparationAllowance.DEFAULT_EXPANSION_UNITS;
        private int maximumOfficeXmlDepth = DEFAULT_XML_DEPTH;
        private @Nullable MarkdownLimits markdownLimits;

        private Builder() {}

        public Builder links(org.libprunus.document.link.LinkDecision decision) {
            links = Objects.requireNonNull(decision);
            return this;
        }

        public Builder maximumTemplateBytes(long maximumTemplateBytes) {
            this.maximumTemplateBytes = maximumTemplateBytes;
            return this;
        }

        public Builder maximumExpandedBytes(long maximumExpandedBytes) {
            this.maximumExpandedBytes = maximumExpandedBytes;
            return this;
        }

        public Builder maximumPackageEntries(int maximumPackageEntries) {
            this.maximumPackageEntries = maximumPackageEntries;
            return this;
        }

        public Builder maximumMarkers(int maximumMarkers) {
            this.maximumMarkers = maximumMarkers;
            return this;
        }

        public Builder maximumNesting(int maximumNesting) {
            this.maximumNesting = maximumNesting;
            return this;
        }

        public Builder maximumValueCharacters(int maximumValueCharacters) {
            this.maximumValueCharacters = maximumValueCharacters;
            return this;
        }

        public Builder maximumItems(int maximumItems) {
            this.maximumItems = maximumItems;
            return this;
        }

        public Builder maximumExpansionUnits(long limit) {
            maximumExpansionUnits = limit;
            return this;
        }

        public Builder markdownLimits(MarkdownLimits markdownLimits) {
            this.markdownLimits = Objects.requireNonNull(markdownLimits);
            return this;
        }

        public Builder maximumOfficeXmlDepth(int maximumOfficeXmlDepth) {
            if (maximumOfficeXmlDepth < 1) {
                DocumentRefusal.WORD_XML_DEPTH.log(Stage.CONFIGURE);
                throw new IllegalArgumentException("Word XML depth must be positive");
            }
            this.maximumOfficeXmlDepth = maximumOfficeXmlDepth;
            return this;
        }

        public WordLimits build() {
            return new WordLimits(this);
        }
    }
}
