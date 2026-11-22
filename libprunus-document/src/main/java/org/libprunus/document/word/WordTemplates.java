package org.libprunus.document.word;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Optional;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.openxml4j.opc.ContentTypes;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.internal.PackagePropertiesPart;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.xmlbeans.XmlException;
import org.libprunus.document.template.TemplateDeclaration;
import org.libprunus.document.template.TemplateField;
import org.libprunus.document.template.TemplateValueMismatch;
import org.libprunus.document.template.TemplateValues;

public final class WordTemplates {
    private WordTemplates() {}

    public static WordInspection inspect(InputStream template, WordLimits limits) throws IOException {
        try (WordSpool spool = WordSpool.copyOf(template, limits, PackageAccess.READ)) {
            return switch (spool.content()) {
                case WordSpool.Content.Rejected rejected -> new WordInspection.Rejected(rejected.reason());
                case WordSpool.Content.Accepted accepted -> inspect(accepted);
            };
        }
    }

    /** Writes to {@code out} only when the result is {@link WordFill.Filled}. */
    public static WordFill fill(InputStream template, TemplateValues values, WordLimits limits, OutputStream out)
            throws IOException {
        try (WordSpool spool = WordSpool.copyOf(template, limits, PackageAccess.READ_WRITE)) {
            return switch (spool.content()) {
                case WordSpool.Content.Rejected rejected -> new WordFill.Rejected(rejected.reason());
                case WordSpool.Content.Accepted accepted -> fill(accepted, values, limits, out);
            };
        }
    }

    private static Optional<XWPFDocument> open(OPCPackage wordPackage) throws IOException {
        try {
            XWPFDocument document = new XWPFDocument(wordPackage);
            // POI reads the extended and custom properties only here, and saving fails late on a core part it
            // could not parse, which it keeps as a plain part after logging.
            document.getProperties();
            return holdsUnreadableCoreProperties(wordPackage) ? Optional.empty() : Optional.of(document);
        } catch (POIXMLException unreadable) {
            return Optional.empty();
        } catch (IllegalArgumentException failure) {
            return unreadableXml(failure);
        }
    }

    private static boolean holdsUnreadableCoreProperties(OPCPackage wordPackage) {
        for (PackagePart part : wordPackage.getPartsByContentType(ContentTypes.CORE_PROPERTIES_PART)) {
            if (!(part instanceof PackagePropertiesPart)) {
                return true;
            }
        }
        return false;
    }

    private static Optional<XWPFDocument> unreadableXml(IllegalArgumentException failure) {
        if (failure.getCause() instanceof XmlException) {
            return Optional.empty();
        }
        throw failure;
    }

    private static WordInspection inspect(WordSpool.Content.Accepted accepted) throws IOException {
        Optional<XWPFDocument> document = open(accepted.wordPackage());
        if (document.isEmpty()) {
            return new WordInspection.Rejected(WordRejection.NOT_A_WORD_DOCUMENT);
        }
        return switch (WordAnalysis.of(document.get())) {
            case WordAnalysis.Analyzed analyzed -> new WordInspection.Declared(analyzed.placedFields());
            case WordAnalysis.Refused(TemplateDeclaration.Refusal refusal, WordLocation location) ->
                new WordInspection.Refused(refusal.reason(), refusal.marker(), location);
            case WordAnalysis.Misplaced misplaced ->
                new WordInspection.Misplaced(misplaced.reason(), misplaced.location());
        };
    }

    private static WordFill fill(
            WordSpool.Content.Accepted accepted, TemplateValues values, WordLimits limits, OutputStream out)
            throws IOException {
        // A package opened read-only cannot be saved; the spool reverts it, so the spooled file is never rewritten.
        Optional<XWPFDocument> opened = open(accepted.wordPackage());
        if (opened.isEmpty()) {
            return new WordFill.Rejected(WordRejection.NOT_A_WORD_DOCUMENT);
        }
        XWPFDocument document = opened.get();
        return switch (WordAnalysis.of(document)) {
            case WordAnalysis.Analyzed analyzed -> fill(new Filling(analyzed, document, values, limits), out);
            case WordAnalysis.Refused(TemplateDeclaration.Refusal refusal, WordLocation location) ->
                new WordFill.Refused(refusal.reason(), refusal.marker(), location);
            case WordAnalysis.Misplaced misplaced -> new WordFill.Misplaced(misplaced.reason(), misplaced.location());
        };
    }

    private record Filling(
            WordAnalysis.Analyzed analyzed, XWPFDocument document, TemplateValues values, WordLimits limits) {}

    private static WordFill fill(Filling filling, OutputStream out) throws IOException {
        List<TemplateField> fields = filling.analyzed().fields();
        Optional<TemplateValues.Mismatch> mismatch = filling.values().mismatchAgainst(fields);
        if (mismatch.isPresent()) {
            return new WordFill.Unfilled(
                    refusalOf(mismatch.get().reason()), mismatch.get().value());
        }
        Optional<String> overItemLimit = WordValues.partOverItemLimit(
                filling.analyzed().parts(), filling.values(), filling.limits().maximumItems());
        if (overItemLimit.isPresent()) {
            return new WordFill.Unfilled(WordValueRefusal.TOO_MANY_ITEMS, overItemLimit.get());
        }
        return switch (WordValues.prepare(fields, filling.values(), filling.document(), filling.limits())) {
            case WordValues.Unready unready -> new WordFill.Unfilled(unready.reason(), unready.value());
            case WordValues.Ready ready -> {
                Optional<WordFill.Unfilled> unfilled = WordFilling.apply(filling.analyzed(), ready);
                if (unfilled.isPresent()) {
                    yield unfilled.get();
                }
                WordOutput.write(filling.document(), out);
                yield new WordFill.Filled();
            }
        };
    }

    private static WordValueRefusal refusalOf(TemplateValueMismatch mismatch) {
        return switch (mismatch) {
            case MISSING_VALUE -> WordValueRefusal.MISSING_VALUE;
            case UNDECLARED_VALUE -> WordValueRefusal.UNDECLARED_VALUE;
            case WRONG_KIND -> WordValueRefusal.WRONG_KIND;
        };
    }
}
