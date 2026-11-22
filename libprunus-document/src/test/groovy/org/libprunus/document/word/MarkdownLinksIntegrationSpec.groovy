package org.libprunus.document.word

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.BaseTemplates
import org.libprunus.document.word.fixture.FillRun
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import spock.lang.Specification

class MarkdownLinksIntegrationSpec extends Specification {
    private static final String ADDRESS = 'https://example.org/target'

    def 'an inline link is a Word hyperlink to its address as written whatever the scheme and the address is not body text'() {
        when:
        WordReadback result = path.render("See [docs](${destination}) now")

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(result.bytes)
        verifyAll {
            result.bodyTexts() == ['See docs now']
            result.body[0].hyperlinks == ["docs -> ${destination}".toString()]
            links*.text == ['docs']
            links*.target == [destination]
            links*.targetMode == ['External']
            links*.relationshipType == [BaseTemplates.HYPERLINK_RELATIONSHIP]
            links*.tooltip == [null]
            !OutputPackage.documentXml(result.bytes).contains(destination)
        }

        where:
        [path, destination] << RenderPath.withEachPath([
            ['https://example.org/a'],
            ['http://example.org/a?x=1&y=2'],
            ['mailto:team@example.org'],
            ['tel:+15550100'],
            ['ftp://example.org/file.txt'],
            ['file:///example/report.txt'],
            ['javascript:alert(1)'],
            ['app-link:open?item=7'],
            ['/relative/path'],
            ['relative/page.html'],
            ['../up.html'],
            ['//example.org/share'],
            ['#anchor']
        ])
    }

    def 'the title of a link is the tooltip of its hyperlink and is not written as text'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(result.bytes)
        verifyAll {
            result.bodyTexts() == ['docs']
            links*.text == ['docs']
            links*.target == [ADDRESS]
            links*.tooltip == ['More detail']
        }

        where:
        [path, markdown] << RenderPath.withEachPath([
            ["[docs](${ADDRESS} \"More detail\")".toString()],
            ["[docs](${ADDRESS} 'More detail')".toString()],
            ["[docs](${ADDRESS} (More detail))".toString()],
            ["[docs][a]\n\n[a]: ${ADDRESS} \"More detail\"".toString()]
        ])
    }

    def 'reference links in every form are hyperlinks and their definition leaves no text'() {
        when:
        WordReadback result = path.render("See [docs][a], [a] and [a][].\n\n[a]: ${ADDRESS} \"tip\"")

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(result.bytes)
        verifyAll {
            result.bodyTexts() == ['See docs, a and a.']
            links*.text == ['docs', 'a', 'a']
            links*.target == [ADDRESS] * 3
            links*.tooltip == ['tip'] * 3
            !OutputPackage.allText(result.bytes).contains('[a]:')
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a reference without a definition stays text and makes no hyperlink'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == [markdown]
            OutputPackage.hyperlinks(result.bytes).isEmpty()
            OutputPackage.relationshipsOfType(result.bytes, BaseTemplates.HYPERLINK_RELATIONSHIP).isEmpty()
        }

        where:
        [path, markdown] << RenderPath.withEachPath([['[missing]'], ['[docs][missing]'], ['[docs][]']])
    }

    def 'an address between angle brackets or written on its own is a hyperlink whose text is as written and whose target is the address the parser gives'() {
        when:
        WordReadback result = path.render("See ${markdown} now")

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(result.bytes)
        verifyAll {
            result.bodyTexts() == ["See ${linkText} now".toString()]
            links*.text.join('') == linkText
            links*.target.toSet() == [expectedTarget] as Set
            links*.targetMode.toSet() == ['External'] as Set
        }

        where:
        [path, markdown, linkText, expectedTarget] << RenderPath.withEachPath([
            ['<https://example.org/auto>', 'https://example.org/auto', 'https://example.org/auto'],
            ['<javascript:alert(1)>', 'javascript:alert(1)', 'javascript:alert(1)'],
            ['<team@example.org>', 'team@example.org', 'mailto:team@example.org'],
            ['https://example.org/bare', 'https://example.org/bare', 'https://example.org/bare'],
            ['www.example.org', 'www.example.org', 'http://www.example.org']
        ])
    }

    def 'several links in a paragraph keep their own addresses in the order they were written'() {
        when:
        WordReadback result = path.render('[one](https://example.org/1 "first") then [two](mailto:team@example.org) then [three](https://example.org/3)')

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(result.bytes)
        verifyAll {
            result.bodyTexts() == ['one then two then three']
            links*.text == ['one', 'two', 'three']
            links*.target == ['https://example.org/1', 'mailto:team@example.org', 'https://example.org/3']
            links*.tooltip == ['first', null, null]
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a link whose text changes emphasis keeps one address on every part and the formatting of each part'() {
        when:
        WordReadback result = path.render("See [a *b* **c** d](${ADDRESS} \"tip\") now")

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(result.bytes)
        verifyAll {
            result.bodyTexts() == ['See a b c d now']
            links*.text.join('') == 'a b c d'
            links*.target.toSet() == [ADDRESS] as Set
            links*.tooltip.toSet() == ['tip'] as Set
            result.propertyValuesOver(0, 'b', 'formatting') == ['italic']
            result.propertyValuesOver(0, 'c', 'formatting') == ['bold']
            result.propertyValuesOver(0, 'See ', 'formatting') == ['plain']
            result.propertyValuesOver(0, ' now', 'formatting') == ['plain']
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a link is a hyperlink in a heading, a quote, a list item and a table cell'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(result.bytes)
        verifyAll {
            result.bodyTexts().findAll { !it.isEmpty() } == expectedParagraphs
            result.tableTexts() == expectedTables
            links*.text == ['docs']
            links*.target == [ADDRESS]
            !OutputPackage.documentXml(result.bytes).contains(ADDRESS)
        }

        where:
        [path, markdown, expectedParagraphs, expectedTables] << RenderPath.withEachPath([
            ["# See [docs](${ADDRESS})".toString(), ['See docs'], []],
            ["> [docs](${ADDRESS})".toString(), ['docs'], []],
            ["- [docs](${ADDRESS})".toString(), ['docs'], []],
            ["| head |\n|---|\n| [docs](${ADDRESS}) |".toString(), [], [[['head'], ['docs']]]]
        ])
    }

    def 'an image inside a link is a hyperlink holding the alt text alone'() {
        when:
        WordReadback result = path.render("[![site map](https://example.org/map.png)](${ADDRESS})")

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(result.bytes)
        verifyAll {
            result.bodyTexts() == ['site map']
            links*.text == ['site map']
            links*.target == [ADDRESS]
            !OutputPackage.allText(result.bytes).contains('map.png')
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a link in a cell past the header columns is ignored with the cell and adds no hyperlink'() {
        when:
        WordReadback result = path.render("| a |\n|---|\n| b | [c](${ADDRESS}) |")

        then:
        verifyAll {
            result.tableTexts() == [[['a'], ['b']]]
            OutputPackage.hyperlinks(result.bytes).isEmpty()
            OutputPackage.relationshipsOfType(result.bytes, BaseTemplates.HYPERLINK_RELATIONSHIP).isEmpty()
            !OutputPackage.allText(result.bytes).contains(ADDRESS)
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'an inline link in a header is a hyperlink of the header and the body holds none'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Body').header('{{note}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', "[docs](${ADDRESS} \"tip\")").build())

        then:
        String headerPart = OutputPackage.entryNames(run.bytes).find { it ==~ /word\/header\d+\.xml/ }
        headerPart != null
        List<Map<String, Object>> headerLinks = OutputPackage.hyperlinks(run.bytes, headerPart)
        verifyAll {
            run.result == new WordFill.Filled()
            run.readback().headers == [['docs']]
            headerLinks*.text == ['docs']
            headerLinks*.target == [ADDRESS]
            headerLinks*.targetMode == ['External']
            headerLinks*.tooltip == ['tip']
            OutputPackage.hyperlinks(run.bytes).isEmpty()
        }
    }

    def 'an inline link value in the middle of a paragraph is a hyperlink between the text around it'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Go to {{note}} now').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', "[docs](${ADDRESS})").build())

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(run.bytes)
        verifyAll {
            run.result == new WordFill.Filled()
            run.readback().bodyTexts() == ['Go to docs now']
            links*.text == ['docs']
            links*.target == [ADDRESS]
            !OutputPackage.documentXml(run.bytes).contains(ADDRESS)
        }
    }

    def 'a link with an empty destination writes its words and no hyperlink and its title is not written'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == ['See words now']
            result.body[0].hyperlinks == []
            OutputPackage.hyperlinks(result.bytes).isEmpty()
            OutputPackage.relationshipsOfType(result.bytes, BaseTemplates.HYPERLINK_RELATIONSHIP).isEmpty()
            !OutputPackage.documentXml(result.bytes).contains('tooltip')
        }

        where:
        [path, markdown] << RenderPath.withEachPath([
            ['See [words](<>) now'],
            ['See [words](<> "tip") now']
        ])
    }

    def 'an empty title sets no tooltip on the hyperlink'() {
        when:
        WordReadback result = path.render("[docs](${ADDRESS} \"\")")

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(result.bytes)
        verifyAll {
            result.bodyTexts() == ['docs']
            links*.target == [ADDRESS]
            links*.tooltip == [null]
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a link inside a footnote is a hyperlink of the footnotes part with its relationship there and the body holds none'() {
        when:
        WordReadback result = path.render("A[^1].\n\n[^1]: See [docs](${ADDRESS} \"tip\").")

        then:
        List<Map<String, Object>> footnoteLinks = OutputPackage.hyperlinks(result.bytes, 'word/footnotes.xml')
        verifyAll {
            result.bodyTexts() == ['A.']
            OutputPackage.referencedFootnotes(result.bytes) == ['See docs.']
            footnoteLinks*.text == ['docs']
            footnoteLinks*.target == [ADDRESS]
            footnoteLinks*.targetMode == ['External']
            footnoteLinks*.tooltip == ['tip']
            OutputPackage.hyperlinks(result.bytes).isEmpty()
            !OutputPackage.documentXml(result.bytes).contains(ADDRESS)
        }

        where:
        path << RenderPath.values().toList()
    }
}
