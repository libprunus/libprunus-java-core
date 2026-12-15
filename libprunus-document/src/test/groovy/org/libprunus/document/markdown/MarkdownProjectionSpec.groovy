package org.libprunus.document.markdown

import static org.libprunus.document.markdown.MarkdownSource.SectionCounter.*
import static org.libprunus.document.markdown.fixture.MarkdownSourceFixtures.*

import org.libprunus.document.markdown.MarkdownProjection.Link
import org.libprunus.document.markdown.MarkdownProjection.Request
import org.libprunus.document.markdown.MarkdownProjection.Result
import org.libprunus.document.markdown.MarkdownSource.SectionBound
import org.libprunus.document.markdown.MarkdownSource.SectionLimit
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.Specification

class MarkdownProjectionSpec extends Specification {
    private static final MarkdownLimits LIMITS = MarkdownLimits.builder().build()
    private static final String REFERENCE = '[name][ref]'
    private static final String ADDRESS = '/café'
    private static final int ENCODED_BYTES = '/caf%C3%A9'.length()
    private static final String REFERENCES = "[ref]: ${ADDRESS}\n\n${REFERENCE} ${REFERENCE}"

    def 'projects actual occurrences on the disclosed code point axis in source order'() {
        given:
        String prefix = '\uFEFF[ref]: /one\r\n\r\n😀 '
        List<String> spellings = ['[A&amp;B](IRCS://example.org)', REFERENCE, REFERENCE,
                                  '<https://example.org>', 'www.example.org']
        List<String> addresses = ['IRCS://example.org', '/one', '/one',
                                  'https://example.org', 'http://www.example.org']
        String body = prefix + spellings.join(' ')
        int cursor = prefix.codePointCount(0, prefix.length())
        def expected = spellings.withIndex().collect { String spelling, int index ->
            int start = cursor
            cursor += spelling.length() + 1
            new Link(start, cursor - 1, addresses[index])
        }

        when:
        def result = project(body)

        then:
        result == new Result.Projected(expected)
    }

    def 'keeps only the proved occurrence when an entity displaces an identical automatic link'() {
        given:
        String literal = 'www.example.org'
        String prefix = "&amp; ${literal}\n\n"
        String body = prefix + literal
        def parsedLinks = descendants(parse(body).root()).findAll { it instanceof org.commonmark.node.Link }
        assert parsedLinks*.destination == ['http://www.example.org'] * 2

        when:
        def result = project(body, 1)

        then:
        result == new Result.Projected([new Link(prefix.length(), body.length(), 'http://www.example.org')])
    }

    def 'projects a provable multiline occurrence and omits a span crossing container markup'() {
        given:
        String spelling = '[first\r\nsecond](/two)'
        String body = spelling + '\n\n> [first\n> second](/three)'

        when:
        def result = project(body, 1)

        then:
        result == new Result.Projected([new Link(0, spelling.length(), '/two')])
    }

    def 'projects a table occurrence after an escaped pipe at the original body offsets'() {
        given:
        String prefix = '| Column |\n| --- |\n| left\\|right '
        String spelling = '[open](/page)'
        String body = prefix + spelling + ' |'

        when:
        def result = project(body)

        then:
        result == new Result.Projected([new Link(prefix.length(), prefix.length() + spelling.length(), '/page')])
    }

    def 'projects only the bound footnote definition in its original source order'() {
        given:
        String first = '[note](/note)'
        String second = '[body](/body)'
        String body = "[^used]: ${first}\n\n[^unused]: [other](/other)\n\n${second}[^used][^used]"
        int note = body.indexOf(first)
        int paragraph = body.indexOf(second)

        when:
        def result = project(body, 2)

        then:
        result == new Result.Projected([new Link(note, note + first.length(), '/note'),
                                        new Link(paragraph, paragraph + second.length(), '/body')])
    }

    def 'keeps the original space in a relative target and omits denied targets and non-link contexts'() {
        given:
        String accepted = '[ok](<relative path>)'
        String body = accepted + '\n\n![www.example.org](/image) `[code](/code)` ' +
                '[bad](javascript:x) [space](<&#32;IRCS://example.org>) [empty]()\n\n' +
                '<div>\n[hidden](/html)\n</div>'

        when:
        def result = project(body, 1, 'relative%20path'.length())

        then:
        result == new Result.Projected([new Link(0, accepted.length(), 'relative path')])
    }

    def 'zero projection allowances admit an empty set of eligible targets'() {
        expect:
        project('[x](javascript:x)', 0, 0) == new Result.Projected([])
    }

    def 'both references fit exactly when each encoded address and each occurrence is funded'() {
        given:
        int start = REFERENCES.indexOf(REFERENCE)
        int second = start + REFERENCE.length() + 1

        when:
        def result = project(REFERENCES, 2, 2 * ENCODED_BYTES)

        then:
        result == new Result.Projected([new Link(start, start + REFERENCE.length(), ADDRESS),
                                        new Link(second, REFERENCES.length(), ADDRESS)])
    }

    def 'a caller cannot remove a link from the projected occurrences'() {
        given:
        String body = '[open](/page)'
        def result = project(body)
        assert result instanceof Result.Projected

        when:
        result.links().clear()

        then:
        thrown(UnsupportedOperationException)
        result.links() == [new Link(0, body.length(), '/page')]
    }

    def 'refuses the entire link projection at the first unfunded occurrence'() {
        when:
        def result = project(REFERENCES, maximumLinks, maximumBytes)

        then:
        result == new Result.Limited(new SectionLimit(counter, SectionBound.INDIVIDUAL))

        where:
        maximumLinks | maximumBytes          || counter
        0            | 0                     || LINK_RECORDS
        1            | 2 * ENCODED_BYTES     || LINK_RECORDS
        2            | 0                     || ENCODED_LINK_ADDRESS_BYTES
        2            | ENCODED_BYTES - 1     || ENCODED_LINK_ADDRESS_BYTES
        2            | ENCODED_BYTES         || ENCODED_LINK_ADDRESS_BYTES
        2            | 2 * ENCODED_BYTES - 1 || ENCODED_LINK_ADDRESS_BYTES
    }

    def 'address #address fits only after accounting for its wire representation and preserves its original target'() {
        given:
        def spelling = "[open](<${address}>)".toString()

        when:
        def result = project(spelling, 1, encodedBytes - missingBytes)

        then:
        result == (missingBytes == 0 ? new Result.Projected([new Link(0, spelling.codePointCount(0, spelling.length()), address)]) :
            new Result.Limited(new SectionLimit(ENCODED_LINK_ADDRESS_BYTES, SectionBound.INDIVIDUAL)))

        where:
        [[address, encodedBytes], missingBytes] << [
            [['/%2f%2F', '/%2f%2F'.length()], ['/%z0', '/%25z0'.length()], ['/%a', '/%25a'.length()],
                ['/café', '/caf%C3%A9'.length()], ['/甲', '/%E7%94%B2'.length()], ['/😀', '/%F0%9F%98%80'.length()],
                ["/a?b=2&c=3#d", '/a?b=2&c=3#d'.length()]], [0, 1]
        ].combinations()
    }

    def 'propagates bounded parser refusals before returning a projection'() {
        given:
        def limits = MarkdownLimits.builder().maximumSourceCharacters(characters).maximumNodes(nodes).build()
        def budget = MarkdownBudget.create(limits, { stopped })

        when:
        def result = MarkdownProjection.project(new Request('[ok](/ok)', budget, 0, 0))

        then:
        result == new Result.Refused(reason)

        where:
        characters | nodes | stopped || reason
        1          | 16    | false   || MarkdownRefusal.SOURCE_LIMIT
        16         | 1     | false   || MarkdownRefusal.NODE_LIMIT
        16         | 16    | true    || MarkdownRefusal.CANCELLED
    }

    private static MarkdownProjection.Result project(String body, int count = Integer.MAX_VALUE, long bytes = Long.MAX_VALUE) {
        MarkdownProjection.project(new Request(body, MarkdownBudget.create(LIMITS, { false }), count, bytes))
    }
}
