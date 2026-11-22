package org.libprunus.document.word;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Optional;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

public final class WordDocuments {
    private static final String MARKDOWN_NAME = "markdown";

    private WordDocuments() {}

    public static WordConversion fromMarkdown(String markdown, WordLimits limits, OutputStream out) throws IOException {
        XWPFDocument document = new XWPFDocument();
        try {
            clearCreation(document);
            return convert(document, markdown, limits, out);
        } finally {
            document.getPackage().revert();
        }
    }

    private static WordConversion convert(XWPFDocument document, String markdown, WordLimits limits, OutputStream out)
            throws IOException {
        if (!WordCharacters.isStorable(markdown)) {
            return new WordConversion.Unconverted(WordValueRefusal.UNSTORABLE_CHARACTER);
        }
        NamedValue named = new NamedValue(MARKDOWN_NAME, markdown);
        return switch (new MarkdownValues(document, limits).parse(named)) {
            case MarkdownParse.Refused refused -> new WordConversion.Unconverted(refused.reason());
            case MarkdownParse.Parsed parsed -> {
                parsed.markdown().appendBlocks();
                WordOutput.write(document, out);
                yield new WordConversion.Converted();
            }
        };
    }

    /** The package stamps the time of creation; a result must not depend on when it was made. */
    private static void clearCreation(XWPFDocument document) {
        var properties = document.getProperties().getCoreProperties().getUnderlyingProperties();
        properties.setCreatedProperty(Optional.empty());
        properties.setModifiedProperty(Optional.empty());
    }
}
