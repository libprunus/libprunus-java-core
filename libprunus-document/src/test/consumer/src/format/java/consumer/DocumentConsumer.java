package consumer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipInputStream;
import org.libprunus.document.template.TemplateValueMismatch;
import org.libprunus.document.template.TemplateValues;
import org.libprunus.document.text.output.TextFill;
import org.libprunus.document.text.output.TextInspection;
import org.libprunus.document.text.output.TextLimits;
import org.libprunus.document.text.output.TextTemplates;
import org.libprunus.document.word.WordDocuments;
import org.libprunus.document.word.inspection.WordInspection;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.markdown.WordConversion;
import org.libprunus.document.word.template.WordFill;
import org.libprunus.document.word.template.WordTemplates;

public final class DocumentConsumer {
    private DocumentConsumer() {}

    public static void main(String[] arguments) throws IOException {
        var declared = (TextInspection.Declared) TextTemplates.inspect("{{value}}");
        assert declared.fields().size() == 1
                && declared.fields().getFirst().name().equals("value");
        var values = TemplateValues.builder().text("value", "1e3").build();
        var textLimits = TextLimits.builder().build();
        assert TextTemplates.fill("{{value}}", values, textLimits).equals(new TextFill.Filled("1e3"));
        var mismatch = (TextFill.Unfilled) TextTemplates.fill("{{missing}}", values, textLimits);
        assert mismatch.reason() == TemplateValueMismatch.MISSING_VALUE
                && mismatch.value().equals("missing");

        var wordLimits = WordLimits.builder()
                .maximumTemplateBytes(1 << 20)
                .maximumExpandedBytes(1 << 20)
                .maximumPackageEntries(64)
                .maximumValueCharacters(1024)
                .maximumNesting(8)
                .maximumItems(8)
                .build();
        var template = new ByteArrayOutputStream();
        var conversion = WordDocuments.fromMarkdown("**{{value}}**", wordLimits, template);
        assert conversion instanceof WordConversion.Converted && template.size() > 0;
        byte[] templateBytes = template.toByteArray();
        var word = (WordInspection.Declared) WordTemplates.inspect(new ByteArrayInputStream(templateBytes), wordLimits);
        assert word.fields().size() == 1 && word.fields().getFirst().name().equals("value");

        var output = new ByteArrayOutputStream();
        var filling = WordTemplates.fill(new ByteArrayInputStream(templateBytes), values, wordLimits, output);
        assert filling instanceof WordFill.Filled && output.size() > 0;
        byte[] filledBytes = output.toByteArray();
        var filled = (WordInspection.Declared) WordTemplates.inspect(new ByteArrayInputStream(filledBytes), wordLimits);
        assert filled.fields().isEmpty();
        assert documentXml(filledBytes).contains(">1e3</w:t>");
    }

    private static String documentXml(byte[] document) throws IOException {
        try (var entries = new ZipInputStream(new ByteArrayInputStream(document))) {
            for (var entry = entries.getNextEntry(); entry != null; entry = entries.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(entries.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("Filled DOCX is missing its document part");
    }
}
