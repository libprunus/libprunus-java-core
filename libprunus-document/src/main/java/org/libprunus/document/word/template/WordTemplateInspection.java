package org.libprunus.document.word.template;

import java.io.IOException;
import java.util.Optional;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.libprunus.document.template.TemplateContract.TemplateSyntax;
import org.libprunus.document.template.syntax.TemplateDeclaration;
import org.libprunus.document.word.inspection.WordInspection;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.inspection.WordRejection;
import org.libprunus.document.word.packagefile.WordPackage;
import org.libprunus.document.word.packagefile.WordSpool;
import org.libprunus.document.word.structure.WordLocation;

final class WordTemplateInspection {
    private WordTemplateInspection() {}

    static WordInspection inspect(WordTemplate template, WordLimits limits, boolean offsets) throws IOException {
        try (WordSpool spool = WordSpool.copyOf(template.content(), limits, PackageAccess.READ)) {
            return switch (spool.content()) {
                case WordSpool.Content.Cancelled ignored -> new WordInspection.Cancelled();
                case WordSpool.Content.Rejected rejected -> new WordInspection.Rejected(rejected.reason());
                case WordSpool.Content.Accepted accepted -> inspect(accepted, template.syntax(), limits, offsets);
            };
        }
    }

    private static WordInspection inspect(
            WordSpool.Content.Accepted accepted, TemplateSyntax syntax, WordLimits limits, boolean offsets)
            throws IOException {
        Optional<XWPFDocument> document = WordPackage.open(accepted.wordPackage());
        if (document.isEmpty()) return new WordInspection.Rejected(WordRejection.NOT_A_WORD_DOCUMENT);
        return switch (WordAnalysis.of(document.get(), syntax, limits.maximumMarkers())) {
            case WordAnalysis.MarkerLimit ignored -> new WordInspection.Rejected(WordRejection.TOO_COMPLEX);
            case WordAnalysis.Analyzed analyzed ->
                new WordInspection.Declared(analyzed.placedFields(offsets), accepted.externalRelationships());
            case WordAnalysis.Refused(TemplateDeclaration.Refusal refusal, WordLocation location) ->
                new WordInspection.Refused(refusal.reason(), refusal.marker(), location);
            case WordAnalysis.Misplaced misplaced ->
                new WordInspection.Misplaced(misplaced.reason(), misplaced.location());
        };
    }
}
