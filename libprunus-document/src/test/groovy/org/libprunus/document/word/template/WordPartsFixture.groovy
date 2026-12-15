package org.libprunus.document.word.template

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.TemplateField
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.packagefile.WordExpansionBudget
import org.libprunus.document.word.structure.WordLocation
import org.libprunus.document.word.structure.content.WordParagraphs
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP

final class WordPartsFixture {
    private WordPartsFixture() {}

    static WordParts.Filler filler(Closure<?> action) {
        new Filler(action)
    }

    private static final class Filler implements WordParts.Filler {
        private final Closure<?> action

        Filler(Closure<?> action) {
            this.action = action
        }

        @Override
        void fill(CTP prototype, XWPFParagraph copy, WordValues item) {
            action.call(prototype, copy, item)
        }
    }

    static XWPFParagraph paragraphWith(XWPFDocument document, String text) {
        WordParagraphs.hosts(document)*.paragraph().find { it.text == text }
    }

    static WordAnalysis.Part nameOnlyPart(String name) {
        WordParts.Extent extent = null
        WordLocation location = null
        new WordAnalysis.Part(name, extent, location)
    }

    static WordParts.Extent extentOf(XWPFDocument document) {
        WordParts.locate(new WordParts.Markers(paragraphWith(document, '{{#x}}'), paragraphWith(document, '{{/x}}')), new IdentityHashMap())
    }

    static List<WordValues> items(XWPFDocument document, int count) {
        def limits = WordLimitsBuilder.limits()
        def budget = new WordExpansionBudget(limits.maximumExpansionUnits(), limits.maximumExpansionUtf8Bytes())
        WordValues.Ready prepared = WordValues.prepare(
                [new TemplateField.Part('x', [new TemplateField.Text('name')])],
                TemplateValues.builder().part('x', (0..<count).collect { TemplateValues.builder().text('name', "n${it}".toString()).build() }).build(),
                document,
                limits, budget, Long.MAX_VALUE) as WordValues.Ready
        prepared.values().part('x')
    }

    static List<List<String>> expand(XWPFDocument document, int count) {
        List<List<String>> calls = []
        WordParts.expand(extentOf(document), items(document, count), new Filler({ prototype, copy, item ->
            calls << [new XWPFParagraph(prototype, document).text, copy.text]
        }), [:])
        calls
    }
}
