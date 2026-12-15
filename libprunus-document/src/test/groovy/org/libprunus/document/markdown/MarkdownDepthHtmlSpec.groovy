package org.libprunus.document.markdown

import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.Node
import org.libprunus.document.markdown.MarkdownDepthHtml.Html
import org.libprunus.document.markdown.fixture.ReferenceParsing
import spock.lang.Specification

class MarkdownDepthHtmlSpec extends Specification {
    private static final String PARAGRAPH_PREFIX = 'paragraph\n'

    def 'only block tags and complete tags release an HTML block at a blank line'() {
        given:
        Node block = ReferenceParsing.parse(opening + '\n\n# Outside').firstChild

        when:
        boolean endsOnBlank = kind.endsOnBlank()

        then:
        verifyAll {
            endsOnBlank == expected
            block instanceof HtmlBlock
            (block.next instanceof Heading) == endsOnBlank
        }

        where:
        kind                        | opening     || expected
        Html.RAW                    | '<script>'  || false
        Html.COMMENT                | '<!--'      || false
        Html.PROCESSING_INSTRUCTION | '<?work'    || false
        Html.DECLARATION            | '<!DOCTYPE' || false
        Html.CHARACTER_DATA         | '<![CDATA[' || false
        Html.BLOCK_TAG              | '<div>'     || true
        Html.COMPLETE_TAG           | '<custom>'  || true
    }

    def 'classifies HTML block starts and respects whether a complete tag can interrupt a paragraph'() {
        given:
        MarkdownDepthHtml html = htmlAt(source)
        Node candidate = ReferenceParsing.parse(prefix + source).lastChild

        when:
        Html actual = html.html(prefix.isEmpty())

        then:
        verifyAll {
            actual == expected
            (actual != Html.NONE) == (candidate instanceof HtmlBlock)
        }

        where:
        source            | prefix           || expected
        '<!-- open'       | PARAGRAPH_PREFIX || Html.COMMENT
        '<?work'          | ''               || Html.PROCESSING_INSTRUCTION
        '<![CDATA['       | ''               || Html.CHARACTER_DATA
        '<!DOCTYPE html>' | ''               || Html.DECLARATION
        '<!'              | ''               || Html.NONE
        '<!9>'            | ''               || Html.NONE
        '<'               | ''               || Html.NONE
        '</'              | ''               || Html.NONE
        '<7tag>'          | ''               || Html.NONE
        '<ScRiPt>'        | PARAGRAPH_PREFIX || Html.RAW
        '<textarea'       | ''               || Html.RAW
        '<style media=x>' | ''               || Html.RAW
        '<script/>'       | ''               || Html.COMPLETE_TAG
        '</script>'       | ''               || Html.COMPLETE_TAG
        '<scriptx>'       | ''               || Html.COMPLETE_TAG
        '<DIV/>'          | ''               || Html.BLOCK_TAG
        '</div>'          | PARAGRAPH_PREFIX || Html.BLOCK_TAG
        '<div\tclass=x>'  | ''               || Html.BLOCK_TAG
        '<div/x>'         | ''               || Html.NONE
        '<dividend>'      | ''               || Html.COMPLETE_TAG
        '<x-1>'           | ''               || Html.COMPLETE_TAG
        '<custom>'        | PARAGRAPH_PREFIX || Html.NONE
        '    <div>'       | ''               || Html.NONE
        'text'            | ''               || Html.NONE
    }

    def 'ends delimiter-terminated HTML only when its terminator appears in the current line'() {
        given:
        MarkdownDepthHtml html = htmlAt(candidate)
        Node block = ReferenceParsing.parse(opening + '\n' + candidate + '\n# Outside').firstChild

        when:
        boolean closes = html.closesHtml(kind)

        then:
        verifyAll {
            closes == expected
            block instanceof HtmlBlock
            closes == (block.next instanceof Heading)
        }

        where:
        kind                        | opening     | candidate                 || expected
        Html.COMMENT                | '<!--'      | 'prefix --> suffix'       || true
        Html.COMMENT                | '<!--'      | '-- >'                    || false
        Html.PROCESSING_INSTRUCTION | '<?work'    | 'prefix ?> suffix'        || true
        Html.PROCESSING_INSTRUCTION | '<?work'    | '? >'                     || false
        Html.DECLARATION            | '<!DOCTYPE' | 'html>'                   || true
        Html.DECLARATION            | '<!DOCTYPE' | 'html'                    || false
        Html.CHARACTER_DATA         | '<![CDATA[' | 'a]]>b'                   || true
        Html.CHARACTER_DATA         | '<![CDATA[' | 'a]] >b'                  || false
        Html.RAW                    | '<script>'  | 'prefix </ScRiPt> suffix' || true
        Html.RAW                    | '<pre>'     | '</STYLE>'                || true
        Html.RAW                    | '<script>'  | '</script'                || false
        Html.RAW                    | '<script>'  | '</script >'              || false
        Html.RAW                    | '<script>'  | '</random>'               || false
        Html.BLOCK_TAG              | '<div>'     | '</div>'                  || false
        Html.COMPLETE_TAG           | '<custom>'  | '</custom>'               || false
    }

    def 'requires a complete generic tag with separated attributes and no suffix'() {
        given:
        MarkdownDepthHtml html = htmlAt(source)
        Node block = ReferenceParsing.parse(source).firstChild
        int afterName = source.indexOf('x') + 1

        when:
        boolean complete = html.completeTag(afterName, closing)

        then:
        verifyAll {
            complete == expected
            complete == (block instanceof HtmlBlock)
        }

        where:
        source                         | closing || expected
        '<x>'                          | false   || true
        '<x/>'                         | false   || true
        '<x / >'                       | false   || false
        '<x'                           | false   || false
        '<x   '                        | false   || false
        '<x> suffix'                   | false   || false
        '<x>\t '                       | false   || true
        '</x  >'                       | true    || true
        '</x/>'                        | true    || false
        '</x attr>'                    | true    || false
        '<x=val>'                      | false   || false
        '<x 1name>'                    | false   || false
        '<x flag \t/>'                 | false   || true
        '<x _a:b.c-9 :flag Z>'          | false   || true
        '<x a = "quoted value" b = v>' | false   || true
        "<x a='quoted value'>"         | false   || true
        '<x a="unfinished>'            | false   || false
        "<x a='unfinished>"            | false   || false
        '<x a='                        | false   || false
        '<x a= >'                      | false   || false
        '<x a=v"bad>'                  | false   || false
        "<x a=v'bad>"                  | false   || false
        '<x a=v=bad>'                  | false   || false
        '<x a=v<bad>'                  | false   || false
        '<x a=v>bad'                   | false   || false
        '<x a=v`bad>'                  | false   || false
    }

    def 'returns the first position after an attribute value or rejects a missing value'() {
        given:
        MarkdownDepthHtml html = htmlAt(source)

        when:
        int end = html.attributeValueEnd(0)

        then:
        end == expectedEnd

        where:
        source       || expectedEnd
        ''           || -1
        '"a b">'     || 5
        "'a b'>"     || 5
        '"a b'       || -1
        "'a b"       || -1
        'word'       || 4
        'word tail'  || 4
        'word"tail'  || 4
        "word'tail"  || 4
        'word=tail'  || 4
        'word<tail'  || 4
        'word>tail'  || 4
        'word`tail'  || 4
        '>tail'      || -1
    }

    def 'allows regex end at the range end or before a lone final terminator for #scenario'() {
        given:
        MarkdownDepthHtml html = htmlAt(source)

        when:
        boolean end = html.regexEnd(position)

        then:
        end == expected

        where:
        scenario                          | source     | position || expected
        'END_OF_RANGE'                    | 'x'        | 1        || true
        'START_OF_LONGER_RANGE'           | 'xy'       | 0        || false
        'BEFORE_FINAL_LETTER'             | 'xy'       | 1        || false
        'BEFORE_FINAL_NEXT_LINE'          | 'x\u0085'  | 1        || true
        'BEFORE_FINAL_LINE_SEPARATOR'    | 'x\u2028'  | 1        || true
        'BEFORE_FINAL_PARAGRAPH_SEPARATOR' | 'x\u2029' | 1        || true
        'BEFORE_INTERNAL_LINE_SEPARATOR' | 'x\u2028y' | 1        || false
    }

    def 'checks permitted attribute name positions for #scenario'() {
        given:
        char character = unit as char

        when:
        List<Boolean> allowed = [
                MarkdownDepthHtml.attributeStart(character),
                MarkdownDepthHtml.attributePart(character)
        ]

        then:
        allowed == [start, part]

        where:
        unit     || start | part
        'a'      || true  | true
        'z'      || true  | true
        'A'      || true  | true
        'Z'      || true  | true
        '_'      || true  | true
        ':'      || true  | true
        '0'      || false | true
        '9'      || false | true
        '.'      || false | true
        '-'      || false | true
        '/'      || false | false
        '@'      || false | false
        '['      || false | false
        '`'      || false | false
        '{'      || false | false
        'é'      || false | false

        scenario = 'U+' + Integer.toHexString(unit.codePointAt(0))
    }

    private static MarkdownDepthHtml htmlAt(String source) {
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        syntax.beginLine(0, source.length())
        syntax.findNonSpace()
        return new MarkdownDepthHtml(syntax.lineView())
    }
}
