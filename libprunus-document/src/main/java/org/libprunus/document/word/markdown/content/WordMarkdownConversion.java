package org.libprunus.document.word.markdown.content;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Optional;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.libprunus.document.markdown.MarkdownBudget;
import org.libprunus.document.markdown.MarkdownLinkTargets;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.inspection.WordRejection;
import org.libprunus.document.word.markdown.WordConversion;
import org.libprunus.document.word.output.WordOutput;
import org.libprunus.document.word.packagefile.WordExpansionBudget;
import org.libprunus.document.word.packagefile.WordPackage;
import org.libprunus.document.word.packagefile.WordSpool;
import org.libprunus.document.word.structure.content.WordCharacters;
import org.libprunus.document.word.structure.content.WordIdentities;
import org.libprunus.document.word.value.WordValueRefusal;

public final class WordMarkdownConversion {
    private WordMarkdownConversion() {}

    public static WordConversion convert(String markdown, WordLimits limits, OutputStream out) throws IOException {
        if (Thread.currentThread().isInterrupted()) return new WordConversion.Cancelled();
        XWPFDocument document = new XWPFDocument();
        try {
            var policy = new MarkdownLinkTargets.Policy(limits.links(), MarkdownLinkTargets.RawHtml.OMIT);
            return ScopedValue.where(MarkdownLinkTargets.POLICY, policy)
                    .call(() -> convert(document, markdown, limits, out, true));
        } finally {
            document.getPackage().revert();
        }
    }

    public sealed interface BaseConversion {
        record Outcome(WordConversion result) implements BaseConversion {}

        record Rejected(WordRejection reason) implements BaseConversion {}
    }

    public static BaseConversion convert(InputStream base, String markdown, WordLimits limits, OutputStream out)
            throws IOException {
        try (WordSpool spool = WordSpool.copyOf(base, limits, PackageAccess.READ_WRITE)) {
            return switch (spool.content()) {
                case WordSpool.Content.Cancelled ignored -> new BaseConversion.Outcome(new WordConversion.Cancelled());
                case WordSpool.Content.Rejected rejected -> new BaseConversion.Rejected(rejected.reason());
                case WordSpool.Content.Accepted accepted -> {
                    var document = WordPackage.open(accepted.wordPackage());
                    yield document.isEmpty()
                            ? new BaseConversion.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)
                            : new BaseConversion.Outcome(convert(document.get(), markdown, limits, out, false));
                }
            };
        }
    }

    private static WordConversion convert(
            XWPFDocument document, String markdown, WordLimits limits, OutputStream out, boolean blank)
            throws IOException {
        if (!WordCharacters.isStorable(markdown)) {
            return new WordConversion.Unconverted(WordValueRefusal.UNSTORABLE_CHARACTER);
        }
        var targets = blank ? MarkdownDestinations.DIRECT_CONVERSION : MarkdownDestinations.CHECKED_PACKAGE;
        var markdownBudget = MarkdownBudget.forWord(
                limits.effectiveMarkdownLimits(), () -> Thread.currentThread().isInterrupted());
        var values = new MarkdownValues(document, limits, new WordIdentities(document), targets, markdownBudget);
        return switch (values.parse(markdown)) {
            case MarkdownValue.SourceLimited ignored -> new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG);
            case MarkdownValue.Cancelled ignored -> new WordConversion.Cancelled();
            case MarkdownValue.Refused refused -> new WordConversion.Unconverted(refused.reason());
            case MarkdownValue.Parsed parsed -> {
                if (Thread.currentThread().isInterrupted()) yield new WordConversion.Cancelled();
                var budget =
                        new WordExpansionBudget(limits.maximumExpansionUnits(), limits.maximumExpansionUtf8Bytes());
                try {
                    parsed.markdown().charge(budget, null);
                } catch (WordExpansionBudget.Exceeded exhausted) {
                    yield new WordConversion.ExpansionLimit();
                }
                if (Thread.currentThread().isInterrupted()) yield new WordConversion.Cancelled();
                if (blank) clearCreation(document);
                parsed.markdown().appendBlocks();
                yield WordOutput.writeUnlessCancelled(document, out)
                        ? new WordConversion.Converted()
                        : new WordConversion.Cancelled();
            }
        };
    }

    /** The package stamps the time of creation; a result must not depend on when it was made. */
    private static void clearCreation(XWPFDocument document) {
        var properties = document.getProperties().getCoreProperties();
        properties.setCreated(Optional.empty());
        properties.setModified(Optional.empty());
    }
}
