package org.libprunus.document.word.inspection;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import javax.xml.parsers.SAXParserFactory;
import org.libprunus.document.template.TemplateValues;
import org.libprunus.document.word.template.WordFill;
import org.libprunus.document.word.template.WordTemplates;
import org.libprunus.file.FileInspectionLimits;

final class WordLimitsXmlDepthProbe {
    public static void main(String[] arguments) throws Exception {
        WordLimits.Builder builder = WordLimits.builder()
                .maximumTemplateBytes(1_000_000)
                .maximumExpandedBytes(1_000_000)
                .maximumPackageEntries(100)
                .maximumNesting(1)
                .maximumValueCharacters(1)
                .maximumItems(1);
        boolean fill = arguments.length > 0 && "--fill".equals(arguments[0]);
        int selection = fill ? 1 : 0;
        if (arguments.length > selection) {
            builder.maximumOfficeXmlDepth(Integer.parseInt(arguments[selection]));
        }
        WordLimits limits = builder.build();
        if (fill) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            WordFill result =
                    WordTemplates.fill(System.in, TemplateValues.builder().build(), limits, output);
            System.out.println(
                    switch (result) {
                        case WordFill.Filled ignored -> WordFill.Filled.class.getSimpleName();
                        case WordFill.Rejected rejected -> rejected.reason().name();
                        case WordFill.Failure failure -> throw new AssertionError(failure);
                    });
            System.out.println(Base64.getEncoder().encodeToString(output.toByteArray()));
        } else {
            var parser = SAXParserFactory.newInstance().newSAXParser();
            System.out.println(parser.getProperty("jdk.xml.maxElementDepth"));
            System.out.println(limits.maximumOfficeXmlDepth());
            System.out.println(fileDefaultDepth());
        }
    }

    private static int fileDefaultDepth() {
        return FileInspectionLimits.builder()
                .maximumExpandedBytes(1)
                .maximumMembers(1)
                .maximumDepth(1)
                .jsonMaximumDepth(1)
                .jsonMaximumNumberLength(1)
                .jsonMaximumStringLength(1)
                .jsonMaximumNameLength(1)
                .build()
                .maximumOfficeXmlDepth();
    }
}
