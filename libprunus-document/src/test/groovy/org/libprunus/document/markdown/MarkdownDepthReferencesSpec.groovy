package org.libprunus.document.markdown

import org.commonmark.node.LinkReferenceDefinition
import org.commonmark.node.Node
import org.libprunus.document.markdown.fixture.ReferenceParsing
import spock.lang.Specification

class MarkdownDepthReferencesSpec extends Specification {
    private static final int LABEL_LIMIT = 999
    private static final int DESTINATION_PARENTHESIS_LIMIT = 32
    private static final List<List<String>> TARGET_DEFINITION = [['/target', null]]

    def 'reset permits a new paragraph to commit a definition after ordinary text'() {
        given:
        String source = 'plain text\n\n[r]: /target'
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        MarkdownDepthReferences references = new MarkdownDepthReferences(syntax)
        syntax.beginLine(0, source.indexOf('\n'))
        references.addLine()
        List<List<String>> parsed = definitions(ReferenceParsing.parse(source))

        when:
        references.reset()
        syntax.beginLine(source.lastIndexOf('\n') + 1, source.length())
        boolean committed = references.addLine()

        then:
        verifyAll {
            committed
            !references.ordinaryText()
            parsed == TARGET_DEFINITION
        }
    }

    def 'a blank quote line with a partial tab commits no definition at the start of a paragraph'() {
        given:
        String source = '>\t'
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        MarkdownDepthReferences references = new MarkdownDepthReferences(syntax)
        List<List<String>> parsed = definitions(ReferenceParsing.parse(source))

        when:
        boolean committed = addQuotedLine(syntax, references, 0, source.length())

        then:
        verifyAll {
            !committed
            references.ordinaryText()
            parsed.isEmpty()
        }
    }

    def 'a blank quote line with a partial tab leaves only pending labels and open titles able to continue'() {
        given:
        String first = '> ' + prior
        String throughBlank = first + '\n>\t'
        String source = throughBlank + '\n> ' + probe
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        MarkdownDepthReferences references = new MarkdownDepthReferences(syntax)
        addQuotedLine(syntax, references, 0, first.length())
        List<List<String>> parsed = definitions(ReferenceParsing.parse(throughBlank))

        when:
        boolean blankCommit = addQuotedLine(syntax, references, first.length() + 1, throughBlank.length())
        boolean probeCommit = addQuotedLine(syntax, references, throughBlank.length() + 1, source.length())

        then:
        verifyAll {
            !blankCommit
            probeCommit == expectedCommit
            references.ordinaryText() == ordinary
            parsed == expectedDefinitions
        }

        where:
        prior                 | probe              || expectedCommit | ordinary | expectedDefinitions
        '[ref'                | 'more]: /target'   || true           | false    | []
        '[r]:'                | '/target'          || false          | true     | []
        '[r]: /target'        | '"title"'          || false          | true     | TARGET_DEFINITION
        '[r]: /target "open'  | 'close"'           || true           | false    | []
        'plain text'          | '[r]: /target'     || false          | true     | []
    }

    def 'the pinned parser creates a definition for a continued label at the limit with a quote tab'() {
        given:
        String first = '> [' + label
        String source = first + '\n' + continuation
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        MarkdownDepthReferences references = new MarkdownDepthReferences(syntax)
        addQuotedLine(syntax, references, 0, first.length())
        boolean parserHasDefinition = !definitions(ReferenceParsing.parse(source)).isEmpty()

        when:
        boolean committed = addQuotedLine(syntax, references, first.length() + 1, source.length())

        then:
        verifyAll {
            parserHasDefinition
            committed == expectedPreflightCommit
            references.ordinaryText() == !expectedPreflightCommit
        }

        where:
        label                      | continuation        || expectedPreflightCommit
        'ref'                      | '>\tmore]: /target' || true
        'a'.repeat(LABEL_LIMIT - 2) | '> a]: /target'    || true
        'a'.repeat(LABEL_LIMIT - 2) | ' >\ta]: /target'  || false
    }

    def 'ordinary text prevents later lines in the same paragraph from becoming definitions'() {
        given:
        List<List<String>> parsed = definitions(ReferenceParsing.parse(source))

        when:
        List actual = scan(source)

        then:
        verifyAll {
            actual == [commits, ordinary]
            parsed == expectedDefinitions
        }

        where:
        source                        || commits              | ordinary | expectedDefinitions
        'plain\n[r]: /target'         || [false, false]       | true     | []
        '   '                         || [false]              | true     | []
        '  [r]: /target'              || [true]               | false    | TARGET_DEFINITION
        '[r]: /target\nplain\n[s]: /s' || [true, false, false] | true     | TARGET_DEFINITION
    }

    def 'commits only a nonempty bracketed label within the parser limit and followed by a colon'() {
        given:
        List<List<String>> parsed = definitions(ReferenceParsing.parse(source))

        when:
        List actual = scan(source)

        then:
        verifyAll {
            actual == [commits, ordinary]
            parsed == expectedDefinitions
        }

        where:
        source                                         || commits       | ordinary | expectedDefinitions
        '['                                            || [false]       | false    | []
        '[open'                                        || [false]       | false    | []
        '[r]'                                          || [false]       | true     | []
        '[r] /target'                                  || [false]       | true     | []
        '[]: /target'                                  || [false]       | true     | []
        '[ \t]: /target'                               || [false]       | true     | []
        '[a[b]: /target'                               || [false]       | true     | []
        '[a\\[b]: /target'                             || [true]        | false    | TARGET_DEFINITION
        '[a\\zb]: /target'                             || [true]        | false    | TARGET_DEFINITION
        '[\nref]: /target'                             || [false, true] | false    | TARGET_DEFINITION
        '[ref\\\nmore]: /target'                       || [false, true] | false    | TARGET_DEFINITION
        '[' + 'a'.repeat(LABEL_LIMIT) + ']: /target'     || [true]        | false    | TARGET_DEFINITION
        '[' + 'a'.repeat(LABEL_LIMIT + 1) + ']: /target' || [false]       | true     | []
    }

    def 'waits for a destination after the colon and rejects a whitespace-only continuation'() {
        given:
        List<List<String>> parsed = definitions(ReferenceParsing.parse(source))

        when:
        List actual = scan(source)

        then:
        verifyAll {
            actual == [commits, ordinary]
            parsed == expectedDefinitions
        }

        where:
        source               || commits        | ordinary | expectedDefinitions
        '[r]:'               || [false]        | false    | []
        '[r]: \t'            || [false]        | false    | []
        '[r]:\n   '          || [false, false] | true     | []
        '[r]:\n  /target'    || [false, true]  | false    | TARGET_DEFINITION
        '[r]: /target   '    || [true]         | false    | TARGET_DEFINITION
        '[r]: <target>extra' || [false]        | true     | []
        '[r]: /target extra' || [false]        | true     | []
    }

    def 'recognizes a closed angle destination and respects escaped punctuation inside it'() {
        given:
        String source = '[r]: ' + candidate
        List<List<String>> parsed = definitions(ReferenceParsing.parse(source))

        when:
        List actual = scan(source)

        then:
        verifyAll {
            actual == [[committed], !committed]
            parsed == expectedDefinitions
        }

        where:
        candidate        || committed | expectedDefinitions
        '<>'             || true      | [['', null]]
        '<a b>'          || true      | [['a b', null]]
        '<a\\>b>'        || true      | [['a>b', null]]
        '<a\\<b>'        || true      | [['a<b', null]]
        '<a<b>'          || false     | []
        '<unfinished'    || false     | []
        '<unfinished\\'  || false     | []
    }

    def 'checks balanced parentheses and the ending of a bare destination for #scenario'() {
        given:
        String source = '[r]: ' + candidate
        List<List<String>> parsed = definitions(ReferenceParsing.parse(source))

        when:
        List actual = scan(source)

        then:
        verifyAll {
            actual == [[committed], !committed]
            parsed == expectedDefinitions
        }

        where:
        scenario                   | candidate                                      || committed | expectedDefinitions
        'PLAIN'                    | '/plain'                                       || true      | [['/plain', null]]
        'NESTED_PARENTHESES'       | '/a(b(c)d)e'                                   || true      | [['/a(b(c)d)e', null]]
        'TRAILING_WHITESPACE'      | '/a(b)c \t'                                    || true      | [['/a(b)c', null]]
        'ESCAPED_OPEN'             | '/a\\(b'                                       || true      | [['/a(b', null]]
        'UNMATCHED_OPEN'           | '/a(b'                                         || false     | []
        'SPACE_INSIDE'             | '/a(b c)'                                      || false     | []
        'UNMATCHED_CLOSE'          | '/a)'                                          || false     | []
        'CLOSE_ONLY'               | ')'                                            || false     | []
        'LEADING_CONTROL'          | '\u0001rest'                                   || false     | []
        'AT_PARENTHESIS_LIMIT'     | parenthesized(DESTINATION_PARENTHESIS_LIMIT)     || true      | [[parenthesized(DESTINATION_PARENTHESIS_LIMIT), null]]
        'ABOVE_PARENTHESIS_LIMIT'  | parenthesized(DESTINATION_PARENTHESIS_LIMIT + 1) || false     | []
    }

    def 'distinguishes optional titles from blank lines and the next definition'() {
        given:
        List<List<String>> parsed = definitions(ReferenceParsing.parse(source))

        when:
        List actual = scan(source)

        then:
        verifyAll {
            actual == [commits, false]
            parsed == expectedDefinitions
        }

        where:
        source                       || commits       | expectedDefinitions
        "[r]: /target 'title'"        || [true]        | [['/target', 'title']]
        '[r]: /target\t"title"'       || [true]        | [['/target', 'title']]
        '[r]: /target (title)'        || [true]        | [['/target', 'title']]
        '[r]: /target\n  "title"'     || [true, true]  | [['/target', 'title']]
        '[r]: /target\n  '            || [true, false] | TARGET_DEFINITION
        '[r]: /target\n[s]: /other'   || [true, true]  | [['/target', null], ['/other', null]]
    }

    def 'commits a title only at its matching delimiter with no trailing text'() {
        given:
        List<List<String>> parsed = definitions(ReferenceParsing.parse(source))

        when:
        List actual = scan(source)

        then:
        verifyAll {
            actual == [commits, ordinary]
            parsed == expectedDefinitions
        }

        where:
        source                            || commits       | ordinary | expectedDefinitions
        '[r]: /target "a\\"b" \t'          || [true]        | false    | [['/target', 'a"b']]
        '[r]: /target (a\\(b)'            || [true]        | false    | [['/target', 'a(b']]
        '[r]: /target "first\nsecond"'    || [false, true] | false    | [['/target', 'first\nsecond']]
        '[r]: /target "unterminated'      || [false]       | false    | []
        '[r]: /target "unterminated\\'    || [false]       | false    | []
        '[r]: /target "title" trailing'   || [false]       | true     | []
        '[r]: /target (nested (title))'   || [false]       | true     | []
    }

    def 'commits a quoted title with a backslash before #scenario'() {
        given:
        String source = '[r]: /target "before \\' + unit + ' after"'
        List<List<String>> parsed = definitions(ReferenceParsing.parse(source))

        when:
        List actual = scan(source)

        then:
        verifyAll {
            actual == [[true], false]
            parsed == [['/target', 'before ' + decoded + ' after']]
        }

        where:
        unit     || decoded
        ' '      || '\\ '
        '!'      || '!'
        '/'      || '/'
        '0'      || '\\0'
        '9'      || '\\9'
        ':'      || ':'
        '@'      || '@'
        'A'      || '\\A'
        'Z'      || '\\Z'
        '['      || '['
        '`'      || '`'
        'a'      || '\\a'
        'z'      || '\\z'
        '{'      || '{'
        '~'      || '~'
        '"'      || '"'
        '\u007F' || '\\' + '\u007F'

        scenario = 'U+' + Integer.toHexString(unit.codePointAt(0))
    }

    private static String parenthesized(int depth) {
        return '('.repeat(depth) + 'a' + ')'.repeat(depth)
    }

    private static boolean addQuotedLine(
            MarkdownDepthSyntax syntax, MarkdownDepthReferences references, int start, int end) {
        syntax.beginLine(start, end)
        syntax.findNonSpace()
        syntax.moveToColumn(syntax.quoteColumn())
        return references.addLine()
    }

    private static List scan(String source) {
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        MarkdownDepthReferences references = new MarkdownDepthReferences(syntax)
        List<Boolean> commits = []
        int start = 0
        for (String line : source.split('\n', -1)) {
            int end = start + line.length()
            syntax.beginLine(start, end)
            commits.add(references.addLine())
            start = end + 1
        }
        return [commits, references.ordinaryText()]
    }

    private static List<List<String>> definitions(Node parent) {
        List<List<String>> found = []
        for (Node child = parent.firstChild; child != null; child = child.next) {
            if (child instanceof LinkReferenceDefinition) {
                found.add([child.destination, child.title])
            } else {
                found.addAll(definitions(child))
            }
        }
        return found
    }
}
