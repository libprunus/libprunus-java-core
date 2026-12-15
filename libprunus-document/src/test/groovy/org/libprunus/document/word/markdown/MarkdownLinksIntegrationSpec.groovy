package org.libprunus.document.word.markdown

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.BaseTemplates
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.template.WordFill
import org.libprunus.document.word.template.fixture.FillRun
import org.spockframework.runtime.model.parallel.Resources
import spock.lang.ResourceLock
import spock.lang.Specification

class MarkdownLinksIntegrationSpec extends Specification {
    private static final String ADDRESS = 'https://example.org/target'

    def 'an inline link with an allowed protocol or a relative address writes one external hyperlink'() {
        when:
        WordReadback result = path.render("See [docs](${destination}) now")

        then:
        List<Map<String, Object>> links = OutputPackage.hyperlinks(result.bytes)
        verifyAll {
            result.bodyTexts() == ['See docs now']
            result.body[0].hyperlinks == ["docs -> ${expectedTarget}".toString()]
            links*.text == ['docs']
            links*.target == [expectedTarget]
            links*.targetMode == ['External']
            links*.relationshipType == [BaseTemplates.HYPERLINK_RELATIONSHIP]
            links*.tooltip == [null]
            !OutputPackage.documentXml(result.bytes).contains(expectedTarget)
        }

        where:
        [path, destination, expectedTarget] << RenderPath.withEachPath([
            ['https://example.org/a', 'https://example.org/a'],
            ['http://example.org/a?x=1&y=2', 'http://example.org/a?x=1&y=2'],
            ['HTTP://example.org/KeepCase?Value=KeepCase#KeepCase', 'HTTP://example.org/KeepCase?Value=KeepCase#KeepCase'],
            ['mailto:team@example.org', 'mailto:team@example.org'],
            ['MAILTO:Team@example.org', 'MAILTO:Team@example.org'],
            ['irc://example.org/channel', 'irc://example.org/channel'],
            ['IRC://example.org/KeepCase', 'IRC://example.org/KeepCase'],
            ['ircs://example.org/channel', 'ircs://example.org/channel'],
            ['xmpp:team@example.org', 'xmpp:team@example.org'],
            ['/relative/path', '/relative/path'],
            ['/relative/KeepCase:Target', '/relative/KeepCase:Target'],
            ['relative/page.html', 'relative/page.html'],
            ['?next=IRC:KeepCase', '?next=IRC:KeepCase'],
            ['../up.html', '../up.html'],
            ['//example.org/share', '//example.org/share'],
            ['#anchor', '#anchor'],
            ['#IRC:KeepCase', '#IRC:KeepCase']
        ])
    }

    def 'an uppercase HTTP target writes one external hyperlink with the original scheme via #path'() {
        when:
        WordReadback result = path.render('[x](HTTP://example.com)')

        then:
        verifyAll {
            result.bodyTexts() == ['x']
            OutputPackage.hyperlinks(result.bytes)*.text == ['x']
            OutputPackage.hyperlinks(result.bytes)*.target == ['HTTP://example.com']
            OutputPackage.relationshipsOfType(result.bytes, BaseTemplates.HYPERLINK_RELATIONSHIP)*.target ==
                    ['HTTP://example.com']
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'a blocked destination keeps the link text and adds no hyperlink relationship'() {
        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == [expected]
            result.body[0].hyperlinks.isEmpty()
            OutputPackage.hyperlinks(result.bytes).isEmpty()
            OutputPackage.relationshipsOfType(result.bytes, BaseTemplates.HYPERLINK_RELATIONSHIP).isEmpty()
        }

        where:
        [path, markdown, expected] << RenderPath.withEachPath([
            ['See [docs](data:text/plain,words) now', 'See docs now'],
            ['See [docs](javascript:alert(1)) now', 'See docs now'],
            ['See [docs](vbscript:message) now', 'See docs now'],
            ['See [docs](tel:+15550100) now', 'See docs now'],
            ['See [docs](ftp://example.org/file.txt) now', 'See docs now'],
            ['See [docs](file:///example/report.txt) now', 'See docs now'],
            ['See [docs](app-link:open?item=7) now', 'See docs now'],
            ['See [docs](httpx://example.org/a) now', 'See docs now'],
            ['See [docs](HTTPX://example.org/a) now', 'See docs now'],
            ['See [docs](mailtox:team@example.org) now', 'See docs now'],
            ['See <javascript:alert(1)> now', 'See javascript:alert(1) now'],
            ['See [docs][a] now\n\n[a]: javascript:alert(1)', 'See docs now']
        ])
    }

    def 'writes a plain label with no hyperlink for a destination containing #name via #path'() {
        given:
        String markdown = "See [docs](<${ADDRESS}&#${codePoint};suffix>) now"

        when:
        WordReadback result = path.render(markdown)

        then:
        List<String> bodyLinks = result.body[0].hyperlinks
        List<String> packageLinkLabels = OutputPackage.hyperlinks(result.bytes)*.text
        List<String> relationshipTargets = OutputPackage.relationshipsOfType(result.bytes, BaseTemplates.HYPERLINK_RELATIONSHIP)*.target
        verifyAll {
            result.bodyTexts() == ['See docs now']
            bodyLinks.isEmpty()
            packageLinkLabels.isEmpty()
            relationshipTargets.isEmpty()
        }

        where:
        [path, name, codePoint] << RenderPath.withEachPath([['C0 control', 9], ['DEL', 127]])
    }

    def 'writes a hyperlink and its relationship for a printable destination via #path'() {
        given:
        String target = ADDRESS + 'suffix'
        String markdown = "See [docs](<${target}>) now"

        when:
        WordReadback result = path.render(markdown)

        then:
        verifyAll {
            result.bodyTexts() == ['See docs now']
            result.body[0].hyperlinks == ["docs -> ${target}".toString()]
            OutputPackage.hyperlinks(result.bytes)*.text == ['docs']
            OutputPackage.relationshipsOfType(result.bytes, BaseTemplates.HYPERLINK_RELATIONSHIP)*.target == [target]
        }

        where:
        path << RenderPath.values().toList()
    }

    @ResourceLock(Resources.LOCALE)
    def 'an uppercase IRC link keeps its original scheme under the Turkish default locale'() {
        setup:
        Locale previous = Locale.getDefault()
        Locale previousDisplay = Locale.getDefault(Locale.Category.DISPLAY)
        Locale previousFormat = Locale.getDefault(Locale.Category.FORMAT)
        // The sanitizer reads the JVM default locale and exposes no locale setting.
        Locale.setDefault(Locale.forLanguageTag('tr'))

        when:
        WordReadback result = path.render('See [docs](IRC://example.org/KeepCase) now')

        then:
        verifyAll {
            result.bodyTexts() == ['See docs now']
            OutputPackage.hyperlinks(result.bytes)*.target == ['IRC://example.org/KeepCase']
            OutputPackage.relationshipsOfType(result.bytes, BaseTemplates.HYPERLINK_RELATIONSHIP).size() == 1
        }

        cleanup:
        Locale.setDefault(previous)
        Locale.setDefault(Locale.Category.DISPLAY, previousDisplay)
        Locale.setDefault(Locale.Category.FORMAT, previousFormat)

        where:
        path << RenderPath.values().toList()
    }

    def 'HTML whitespace before an explicit scheme leaves only the link label'() {
        when:
        WordReadback result = path.render("See [docs](<&#32;&#9;&#10;&#12;&#13;${destination}&#13;&#12;&#10;&#9;&#32;>) now")

        then:
        verifyAll {
            result.bodyTexts() == ['See docs now']
            OutputPackage.hyperlinks(result.bytes).isEmpty()
            OutputPackage.relationshipsOfType(result.bytes, BaseTemplates.HYPERLINK_RELATIONSHIP).isEmpty()
        }

        where:
        [path, destination] << RenderPath.withEachPath([[ADDRESS], ['IRC://example.org/KeepCase']])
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
            run.result instanceof WordFill.Filled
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
            run.result instanceof WordFill.Filled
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
            !OutputPackage.allText(result.bytes).contains('tip')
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

    def 'a link inside a footnote appears as a hyperlink in the footnotes part and the body holds none'() {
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
