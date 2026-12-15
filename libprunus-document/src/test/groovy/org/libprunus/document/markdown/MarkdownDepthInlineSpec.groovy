package org.libprunus.document.markdown

import java.util.regex.MatchResult
import java.util.regex.Pattern
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.Text
import org.libprunus.document.markdown.MarkdownDepthInline.Depth
import org.libprunus.document.markdown.fixture.ReferenceParsing
import org.libprunus.document.rendering.MarkdownLimits
import spock.lang.Specification

class MarkdownDepthInlineSpec extends Specification {
    private static final int CAP = MarkdownLimits.PARSER_NESTING
    private static final Pattern ESCAPE_GROUPS = ~/\\(.)|&([^;]+);/

    def 'preserves the incoming depth for an empty range or a depth already over the selected allowance'() {
        given:
        MarkdownDepthInline inline = inlineFor(source)
        Depth initial = new Depth(openers as long, wrapper)

        when:
        Depth actual = inline.measure(0, source.length(), initial)

        then:
        verifyAll {
            actual == initial
            !inline.exceeded()
        }

        where:
        source  | openers | wrapper
        ''      | 3       | true
        '[more' | CAP + 1 | false
        '[more' | CAP     | true
    }

    def 'charges eligible delimiter runs and leaves whitespace-followed and trailing runs uncharged'() {
        given:
        MarkdownDepthInline inline = inlineFor(source)
        List<String> parsedKinds = descendants(ReferenceParsing.parse(source).firstChild)
                .findAll { !(it instanceof Text) }
                .collect { it.class.simpleName }

        when:
        Depth actual = inline.measure(0, source.length(), Depth.EMPTY)

        then:
        verifyAll {
            actual == new Depth(openers as long, false)
            parsedKinds == wrappers
            !inline.exceeded()
        }

        where:
        source            || openers | wrappers
        'x *word*'        || 1       | ['Emphasis']
        'x **word**'      || 2       | ['StrongEmphasis']
        'x ***word***'    || 3       | ['Emphasis', 'StrongEmphasis']
        'x __word__'      || 2       | ['StrongEmphasis']
        'x ~word~'        || 1       | ['Strikethrough']
        'x ~~word~~'      || 2       | ['Strikethrough']
        'x ~~~unfinished' || 2       | []
        'x ** word**'     || 0       | []
        'x __\tword__'    || 0       | []
        'x ~~ word~~'     || 0       | []
        'x *word*, tail'  || 2       | ['Emphasis']
        'x trailing ***' || 0       | []
    }

    def 'carries one autolink allowance across ranges and saturates one beyond the selected allowance'() {
        given:
        MarkdownDepthInline inline = inlineFor(source)
        Depth initial = new Depth(initialOpeners as long, initialLink)

        when:
        Depth actual = inline.measure(0, source.length(), initial)

        then:
        verifyAll {
            actual == new Depth(expectedOpeners as long, expectedLink)
            actual.total() == expectedTotal
            !inline.exceeded()
        }

        where:
        source                | initialOpeners | initialLink || expectedOpeners | expectedLink | expectedTotal
        'a: b'                | 2              | true        || 2               | true         | 3
        'plain'               | 2              | true        || 2               | true         | 3
        'https://example.org' | 2              | true        || 2               | true         | 3
        '[leaf'               | 2              | true        || 3               | true         | 4
        '[leaf'               | CAP - 1        | false       || CAP             | false        | CAP
        '**leaf'              | CAP - 2        | true        || CAP             | true         | CAP + 1
    }

    def 'reserves an extension wrapper for autolink text and excludes links already explicit in the range'() {
        given:
        MarkdownDepthInline inline = inlineFor(source)
        List<String> parsedLinkText = descendants(ReferenceParsing.parse(source).firstChild)
                .findAll { it instanceof Link }
                .collect { link -> descendants(link).findAll { it instanceof Text }*.literal.join('') }

        when:
        boolean shape = inline.hasAutolinkShape(0, source.length())

        then:
        verifyAll {
            shape == extensionWrapper
            parsedLinkText == linkText
        }

        where:
        source                                   || extensionWrapper | linkText
        'https://example.org'                    || true             | ['https://example.org']
        'prefix www.example.org suffix'          || true             | ['www.example.org']
        'a@example.org'                          || true             | ['a@example.org']
        'www\\.example\\.org'                    || true             | ['www.example.org']
        'https&colon;&sol;&sol;example&period;org' || true            | ['https://example.org']
        'a&commat;example&period;org'            || true             | ['a@example.org']
        'www&#46;example&#x2e;org'               || true             | ['www.example.org']
        '[leaf](https://example.org)'            || false            | ['leaf']
        '<https://example.org>'                  || false            | ['https://example.org']
        '[leaf](/target) www.example.org'        || true             | ['leaf', 'www.example.org']
        'plain punctuation: at @, dot . and &.'  || false            | []
    }

    def 'the autolink probe reads only the requested range'() {
        given:
        String source = 'https://example.org/outside ' + range + ' https://example.org/after'
        MarkdownDepthInline inline = inlineFor(source)
        int start = source.indexOf(range)

        when:
        boolean shape = inline.hasAutolinkShape(start, start + range.length())

        then:
        shape == expected

        where:
        range             || expected
        'plain text'      || false
        'www.example.org' || true
    }

    def 'decodes an escape or replaces an invalid code point for #scenario'() {
        given:
        MatchResult match = ESCAPE_GROUPS.matcher(escape).results().findFirst().orElseThrow()

        when:
        String decoded = MarkdownDepthInline.decodeEscape(match)

        then:
        decoded == expected

        where:
        scenario               | escape       || expected
        'ESCAPED_PERIOD'       | '\\.'        || '.'
        'ESCAPED_BACKSLASH'    | '\\\\'       || '\\'
        'DECIMAL_PERIOD'       | '&#46;'      || '.'
        'UPPERCASE_HEX_DIGIT'  | '&#x2E;'     || '.'
        'UPPERCASE_HEX_PREFIX' | '&#X2e;'     || '.'
        'DECIMAL_NUL'          | '&#0;'       || '�'
        'HEX_NUL'              | '&#x0;'      || '�'
        'BEFORE_SURROGATES'    | '&#xD7FF;'   || '\uD7FF'
        'FIRST_SURROGATE'      | '&#xD800;'   || '�'
        'LAST_SURROGATE'       | '&#xDFFF;'   || '�'
        'AFTER_SURROGATES'     | '&#xE000;'   || '\uE000'
        'SUPPLEMENTARY_SCALAR' | '&#x1F600;'  || '😀'
        'ABOVE_UNICODE_RANGE'  | '&#1114112;' || '�'
    }

    def 'decodes every recognized named entity as the pinned parser does'() {
        given:
        Pattern textEscape = MarkdownDepthInline.TEXT_ESCAPE
        MatchResult match = textEscape.matcher(entity).results().findFirst().orElseThrow()
        Node text = ReferenceParsing.parse(entity).firstChild.firstChild

        when:
        String decoded = MarkdownDepthInline.decodeEscape(match)

        then:
        verifyAll {
            match.group() == entity
            text instanceof Text
            text.next == null
            text.literal == expected
            decoded == text.literal
        }

        where:
        entity     || expected
        '&colon;'  || ':'
        '&commat;' || '@'
        '&period;' || '.'
        '&sol;'    || '/'
    }

    def 'completion records an exceeded cap and a later shallow range cannot clear it'() {
        given:
        MarkdownDepthInline inline = inlineFor('')
        Depth depth = new Depth(openers as long, wrapper)

        when:
        inline.complete(depth)
        inline.complete(0L)

        then:
        inline.exceeded() == expected

        where:
        openers | wrapper || expected
        CAP - 2 | true    || false
        CAP - 1 | false   || false
        CAP - 1 | true    || false
        CAP     | false   || false
        CAP     | true    || true
        CAP + 1 | false   || true
    }

    private static MarkdownDepthInline inlineFor(String source) {
        return new MarkdownDepthInline(new MarkdownDepthSyntax(source), CAP)
    }

    private static List<Node> descendants(Node parent) {
        List<Node> found = []
        for (Node child = parent.firstChild; child != null; child = child.next) {
            found.add(child)
            found.addAll(descendants(child))
        }
        return found
    }
}
