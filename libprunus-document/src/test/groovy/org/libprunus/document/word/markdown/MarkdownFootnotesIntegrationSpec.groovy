package org.libprunus.document.word.markdown

import org.libprunus.document.word.fixture.ConversionRun
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import spock.lang.Specification

class MarkdownFootnotesIntegrationSpec extends Specification {

    def 'a footnote reference is a Word footnote reference holding the text of its definition and the definition leaves the body'() {
        when:
        WordReadback result = path.render('Alpha[^1] beta.\n\n[^1]: First note.')

        then:
        verifyAll {
            result.bodyTexts() == ['Alpha beta.']
            result.body[0].footnoteReferences == 1
            result.footnotes == ['First note.']
            OutputPackage.entryNames(result.bytes).contains('word/footnotes.xml')
            !OutputPackage.allText(result.bytes).contains('[^')
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'footnotes are numbered by Word so no label is written and each reference holds its own definition whatever their order'() {
        when:
        WordReadback result = path.render('Alpha[^b] beta[^a].\n\n[^a]: Note A.\n\n[^b]: Note B.')

        then:
        verifyAll {
            result.bodyTexts() == ['Alpha beta.']
            result.footnotes == ['Note B.', 'Note A.']
            OutputPackage.referencedFootnotes(result.bytes) == ['Note B.', 'Note A.']
            !OutputPackage.allText(result.bytes).contains('[^')
            !OutputPackage.documentXml(result.bytes).contains('customMarkFollows')
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a definition of several paragraphs is a footnote of several paragraphs'() {
        when:
        WordReadback result = path.render('Alpha[^1].\n\n[^1]: First paragraph.\n\n    Second paragraph.')

        then:
        verifyAll {
            result.bodyTexts() == ['Alpha.']
            result.footnotes == ['First paragraph.\nSecond paragraph.']
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a definition continued on the next line is one text with a space whatever the line ending'() {
        when:
        WordReadback result = path.render("Alpha[^1].\n\n[^1]: one${lineEnding}    two")

        then:
        verifyAll {
            result.bodyTexts() == ['Alpha.']
            result.footnotes == ['one two']
        }

        where:
        [path, lineEnding] << RenderPath.withEachPath([['\n'], ['\r\n'], ['\r']])
    }

    def 'two references to one definition point to the same native footnote'() {
        when:
        WordReadback result = path.render('x[^1] and y[^1].\n\n[^1]: Shared note.')

        then:
        verifyAll {
            result.bodyTexts() == ['x and y.']
            result.body[0].footnoteReferences == 2
            result.footnotes == ['Shared note.', 'Shared note.']
            OutputPackage.normalFootnoteIds(result.bytes) == ['1']
            OutputPackage.footnoteReferenceIds(result.bytes) == ['1', '1']
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'expansion charges the shared definition once and each visible reference before writing'() {
        given:
        int units = 40
        def limits = WordLimitsBuilder.limits(maximumExpansionUnits: units - shortfall)

        when:
        def run = ConversionRun.of('x[^1] y[^1]\n\n[^1]: Note.', limits)

        then:
        verifyAll {
            run.result == expected
            (run.bytes.length == 0) == (shortfall == 1)
            if (shortfall == 0) {
                OutputPackage.footnoteReferenceIds(run.bytes) == ['1', '1']
                OutputPackage.normalFootnoteIds(run.bytes) == ['1']
            }
        }

        where:
        shortfall || expected
        0         || new WordConversion.Converted()
        1         || new WordConversion.ExpansionLimit()
    }

    def 'a definition nobody references produces no output'() {
        when:
        WordReadback result = path.render('Alpha.\n\n[^1]: Unused note.')

        then:
        verifyAll {
            result.bodyTexts() == ['Alpha.']
            result.body[0].footnoteReferences == 0
            OutputPackage.footnoteReferenceIds(result.bytes).isEmpty()
            OutputPackage.footnoteTextsIfPartPresent(result.bytes).isEmpty()
            !OutputPackage.allText(result.bytes).contains('Unused note.')
            !OutputPackage.allText(result.bytes).contains('[^')
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a reference without a definition stays text and only the reference with a definition becomes a footnote'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == [expectedText]
            OutputPackage.referencedFootnotes(result.bytes) == expectedFootnotes
        }

        where:
        [path, markdown, expectedText, expectedFootnotes] << RenderPath.withEachPath([
            ['Alpha[^missing] beta.', 'Alpha[^missing] beta.', []],
            ['A[^1] B[^2].\n\n[^1]: One.', 'A B[^2].', ['One.']]
        ])
    }

    def 'a footnote reference in a heading, a quote, a list item or a table cell is a footnote reference there'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts().findAll { !it.isEmpty() } == expectedParagraphs
            result.tableTexts() == expectedTables
            OutputPackage.referencedFootnotes(result.bytes) == ['Note.']
            !OutputPackage.documentXml(result.bytes).contains('[^')
        }

        where:
        [path, markdown, expectedParagraphs, expectedTables] << RenderPath.withEachPath([
            ['# Head[^1]\n\n[^1]: Note.', ['Head'], []],
            ['> Quoted[^1]\n\n[^1]: Note.', ['Quoted'], []],
            ['- Item[^1]\n\n[^1]: Note.', ['Item'], []],
            ['| head |\n|---|\n| cell[^1] |\n\n[^1]: Note.', [], [[['head'], ['cell']]]]
        ])
    }

    def 'a footnote reference inside a definition is written as its source text and a definition used only from another definition produces nothing'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == [expectedBody]
            OutputPackage.referencedFootnotes(result.bytes) == expectedFootnotes
            OutputPackage.footnoteTexts(result.bytes).size() == expectedFootnotes.size()
        }

        where:
        [path, markdown, expectedBody, expectedFootnotes] << RenderPath.withEachPath([
            ['Alpha[^a].\n\n[^a]: See also[^b].\n\n[^b]: Second.', 'Alpha.', ['See also[^b].']],
            ['Alpha[^a] beta[^b].\n\n[^a]: See also[^b].\n\n[^b]: Second.', 'Alpha beta.', ['See also[^b].', 'Second.']],
            ['Alpha[^a].\n\n[^a]: Self[^a].', 'Alpha.', ['Self[^a].']]
        ])
    }

    def 'the blocks of a definition are rendered as those blocks inside the footnote'() {
        when:
        WordReadback result = path.render(markdown)
        List<List<String>> outlines = OutputPackage.referencedFootnoteOutlines(result.bytes).collect { it.findAll { line -> line != 'P:' } }

        then:
        verifyAll {
            result.bodyTexts() == ['A.']
            result.tables.isEmpty()
            result.body*.numbering.every { it == null }
            outlines == [expectedOutline]
            !OutputPackage.documentXml(result.bytes).contains('[^')
        }

        where:
        [path, markdown, expectedOutline] << RenderPath.withEachPath([
            ['A[^1].\n\n[^1]: Intro\n\n    | h |\n    |---|\n    | c |', ['P:Intro', 'T:h|c']],
            ['A[^1].\n\n[^1]: Intro\n\n    > quoted', ['P:Intro', 'Q:quoted']],
            ['A[^1].\n\n[^1]: Intro\n\n    - one\n    - two', ['P:Intro', 'L:one', 'L:two']],
            ['A[^1].\n\n[^1]: Intro\n\n    ```\n    code\n    ```', ['P:Intro', 'C:code']]
        ])
    }
}
