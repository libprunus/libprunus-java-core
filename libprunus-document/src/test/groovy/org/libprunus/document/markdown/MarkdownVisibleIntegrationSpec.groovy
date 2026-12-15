package org.libprunus.document.markdown

import static org.libprunus.document.markdown.fixture.MarkdownSourceFixtures.parse

import org.libprunus.document.markdown.MarkdownSource.BlockInput
import org.libprunus.document.markdown.fixture.SectionLedger
import spock.lang.Specification

class MarkdownVisibleIntegrationSpec extends Specification {
    def 'the saved Markdown plan exposes visible text without source delimiters or hidden nodes'() {
        given:
        def planned = MarkdownSource.planBlocks([new BlockInput.Parsed(parse(source))], new SectionLedger())
        assert planned instanceof MarkdownSource.Result.Ready
        def fragments = []

        when:
        MarkdownPlainText.append(planned.plan(), { fragments.add(it) })

        then:
        verifyAll {
            fragments.join() == expected
            fragments.every { !it.isEmpty() }
        }

        where:
        source                                                                                 || expected
        '![caption](example.png)\nvisible\n![trailing](other.png)'                              || 'visible'
        'First <span>inside</span>\nsecond  \nthird'                                           || 'First inside second\nthird'
        '> north\n>\n> south\n\n>\n\nA `sample` B'                                            || 'north\n\nsouth\n\nA sample B'
        '- [x] checked\n- [ ] ![ignored](example.png)\n- ordinary'                              || '☒ checked\n☐\nordinary'
        '| A | B | C |\n| - | - | - |\n| A | | C |\n| A | B | |'                                 || 'A\tB\tC\nA\t\tC\nA\tB\t'
        '    One\n    Two'                                                                     || 'One\nTwo\n'
        '~~~lang\nOne\nTwo\n~~~'                                                               || 'One\nTwo\n'
        '[shown](https://example.org/guide "internal title") and [label](other:target)'        || 'shown and label'
        'Before[^b] and[^a] again[^b].\n\n[^a]: Alpha.\n[^b]: Beta.\n[^unused]: Omitted.'         || 'Before[^1] and[^2] again[^1].\n\n[^1] Beta.\n\n[^2] Alpha.'
        'Note[^e].\n\n[^e]:'                                                                  || 'Note[^1].\n\n[^1]'
        '[^unused]: Omitted.'                                                                   || ''
    }

    def 'a projected footnote uses only the definition belonging to its own parsed block'() {
        given:
        def blocks = [new BlockInput.Parsed(parse('First[^note].\n\n[^note]: One.')),
            new BlockInput.Parsed(parse('Second[^note].\n\n[^note]: Two.'))]
        def planned = MarkdownSource.planBlocks(blocks, new SectionLedger())
        assert planned instanceof MarkdownSource.Result.Ready
        def fragments = []

        when:
        MarkdownPlainText.append(planned.plan(), { fragments.add(it) })

        then:
        fragments.join() == 'First[^1].\n\nSecond[^2].\n\n[^1] One.\n\n[^2] Two.'
    }
}
