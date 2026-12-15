package org.libprunus.document.markdown

import org.commonmark.node.Node
import org.libprunus.document.markdown.fixture.RecordingMemberWork
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.Specification

class MarkdownParseSpec extends Specification {
    private static final MarkdownLimits DEFAULT_LIMITS = MarkdownLimits.builder().build()

    def 'returns a prepared parse with its complete tree'() {
        given:
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownParse.Parsed parsed = result as MarkdownParse.Parsed
        List<String> blockKinds = []
        for (Node block = parsed.tree().root().firstChild; block != null; block = block.next) {
            blockKinds.add(block.class.simpleName)
        }
        verifyAll {
            blockKinds == expectedBlockKinds
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            parsed.tree().root().parent == null
        }

        where:
        source                || expectedBlockKinds
        ''                    || []
        'Plain text.'         || ['Paragraph']
        '# Heading\n\nBody.'  || ['Heading', 'Paragraph']
    }

    def 'returns a closed limit outcome without a partial tree'() {
        given:
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })
        budget.memberWork(work)
        String source = 'x' * (DEFAULT_LIMITS.maximumSourceCharacters() + 1)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.SOURCE_LIMIT)
            budget.retainedSourceCharacters() == 0
        }
    }
}
