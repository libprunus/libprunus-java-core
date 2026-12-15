package org.libprunus.document.rendering

import ch.qos.logback.classic.Level
import org.libprunus.document.rendering.Renderings.IntentPolicy
import org.libprunus.document.rendering.fixture.LogbackRefusalLog
import spock.lang.ResourceLock
import spock.lang.Specification

@ResourceLock('org.libprunus.document.rendering.MarkdownRefusal')
class RenderingsSpec extends Specification {

    private static final RenderResolution RESOLVED_TEXT = new RenderResolution.Resolved(RenderKind.TEXT)
    private static final RenderResolution RESOLVED_MARKDOWN = new RenderResolution.Resolved(RenderKind.MARKDOWN)
    private static final RenderResolution INVALID_INTENT = new RenderResolution.InvalidIntent()
    private static final List<List<Object>> NO_EVENTS = []
    private static final List<List<Object>> SCALAR_MARKDOWN_REFUSAL_EVENTS = [
        [Level.DEBUG, 'Markdown refused: rule=SCALAR_MARKDOWN stage=RESOLVE', null]
    ]

    def "resolves or refuses #intent for #scalarKind using default scalar classification"() {
        when:
        def resolution = Renderings.resolve(scalarKind, Optional.ofNullable(intent))

        then:
        resolution == expectedResolution

        where:
        scalarKind                 | intent                || expectedResolution
        ScalarKind.ONE_LINE_TEXT   | null                  || RESOLVED_TEXT
        ScalarKind.ONE_LINE_TEXT   | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.ONE_LINE_TEXT   | RenderIntent.MARKDOWN || INVALID_INTENT
        ScalarKind.MULTI_LINE_TEXT | null                  || RESOLVED_MARKDOWN
        ScalarKind.MULTI_LINE_TEXT | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.MULTI_LINE_TEXT | RenderIntent.MARKDOWN || RESOLVED_MARKDOWN
        ScalarKind.BOOLEAN         | null                  || RESOLVED_TEXT
        ScalarKind.BOOLEAN         | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.BOOLEAN         | RenderIntent.MARKDOWN || INVALID_INTENT
        ScalarKind.NUMBER          | null                  || RESOLVED_TEXT
        ScalarKind.NUMBER          | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.NUMBER          | RenderIntent.MARKDOWN || INVALID_INTENT
        ScalarKind.DATE            | null                  || RESOLVED_TEXT
        ScalarKind.DATE            | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.DATE            | RenderIntent.MARKDOWN || INVALID_INTENT
        ScalarKind.INSTANT         | null                  || RESOLVED_TEXT
        ScalarKind.INSTANT         | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.INSTANT         | RenderIntent.MARKDOWN || INVALID_INTENT
        ScalarKind.SCALAR_TEXT     | null                  || RESOLVED_TEXT
        ScalarKind.SCALAR_TEXT     | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.SCALAR_TEXT     | RenderIntent.MARKDOWN || INVALID_INTENT
    }

    def "returns #expectedResolution and logs only refusals for #scalarKind with intent #intent under default classification"() {
        given:
        def log = new LogbackRefusalLog(MarkdownRefusal)

        when:
        def resolution = Renderings.resolve(scalarKind, Optional.ofNullable(intent))

        then:
        verifyAll {
            resolution == expectedResolution
            log.events() == expectedEvents
        }

        cleanup:
        log?.close()

        where:
        scalarKind                 | intent                || expectedResolution | expectedEvents
        ScalarKind.ONE_LINE_TEXT   | null                  || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.ONE_LINE_TEXT   | RenderIntent.TEXT     || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.ONE_LINE_TEXT   | RenderIntent.MARKDOWN || INVALID_INTENT     | SCALAR_MARKDOWN_REFUSAL_EVENTS
        ScalarKind.MULTI_LINE_TEXT | null                  || RESOLVED_MARKDOWN  | NO_EVENTS
        ScalarKind.MULTI_LINE_TEXT | RenderIntent.TEXT     || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.MULTI_LINE_TEXT | RenderIntent.MARKDOWN || RESOLVED_MARKDOWN  | NO_EVENTS
        ScalarKind.BOOLEAN         | null                  || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.BOOLEAN         | RenderIntent.TEXT     || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.BOOLEAN         | RenderIntent.MARKDOWN || INVALID_INTENT     | SCALAR_MARKDOWN_REFUSAL_EVENTS
        ScalarKind.NUMBER          | null                  || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.NUMBER          | RenderIntent.TEXT     || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.NUMBER          | RenderIntent.MARKDOWN || INVALID_INTENT     | SCALAR_MARKDOWN_REFUSAL_EVENTS
        ScalarKind.DATE            | null                  || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.DATE            | RenderIntent.TEXT     || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.DATE            | RenderIntent.MARKDOWN || INVALID_INTENT     | SCALAR_MARKDOWN_REFUSAL_EVENTS
        ScalarKind.INSTANT         | null                  || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.INSTANT         | RenderIntent.TEXT     || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.INSTANT         | RenderIntent.MARKDOWN || INVALID_INTENT     | SCALAR_MARKDOWN_REFUSAL_EVENTS
        ScalarKind.SCALAR_TEXT     | null                  || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.SCALAR_TEXT     | RenderIntent.TEXT     || RESOLVED_TEXT      | NO_EVENTS
        ScalarKind.SCALAR_TEXT     | RenderIntent.MARKDOWN || INVALID_INTENT     | SCALAR_MARKDOWN_REFUSAL_EVENTS
    }

    def "rejects a null scalar kind without logging a refusal under default classification"() {
        given:
        def log = new LogbackRefusalLog(MarkdownRefusal)

        when:
        Renderings.resolve(null, Optional.empty())

        then:
        thrown(NullPointerException)
        log.events().isEmpty()

        cleanup:
        log?.close()
    }

    def "returns #expectedResolution and logs only refusals when SCALAR_CLASSIFICATION is selected for #scalarKind with intent #intent"() {
        given:
        def log = new LogbackRefusalLog(MarkdownRefusal)

        when:
        def resolution = Renderings.resolve(scalarKind, Optional.ofNullable(intent), IntentPolicy.SCALAR_CLASSIFICATION)

        then:
        verifyAll {
            resolution == expectedResolution
            log.events() == expectedEvents
        }

        cleanup:
        log?.close()

        where:
        scalarKind                 | intent                || expectedResolution | expectedEvents
        ScalarKind.MULTI_LINE_TEXT | null                  || RESOLVED_MARKDOWN  | NO_EVENTS
        ScalarKind.ONE_LINE_TEXT   | RenderIntent.MARKDOWN || INVALID_INTENT     | SCALAR_MARKDOWN_REFUSAL_EVENTS
    }

    def "returns #expectedResolution with no log for #scalarKind with intent #intent when INTENT_OR_TEXT is selected"() {
        given:
        def log = new LogbackRefusalLog(MarkdownRefusal)

        when:
        def resolution = Renderings.resolve(scalarKind, Optional.ofNullable(intent), IntentPolicy.INTENT_OR_TEXT)

        then:
        verifyAll {
            resolution == expectedResolution
            log.events().isEmpty()
        }

        cleanup:
        log?.close()

        where:
        scalarKind                 | intent                || expectedResolution
        ScalarKind.ONE_LINE_TEXT   | null                  || RESOLVED_TEXT
        ScalarKind.ONE_LINE_TEXT   | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.ONE_LINE_TEXT   | RenderIntent.MARKDOWN || RESOLVED_MARKDOWN
        ScalarKind.MULTI_LINE_TEXT | null                  || RESOLVED_TEXT
        ScalarKind.MULTI_LINE_TEXT | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.MULTI_LINE_TEXT | RenderIntent.MARKDOWN || RESOLVED_MARKDOWN
        ScalarKind.BOOLEAN         | null                  || RESOLVED_TEXT
        ScalarKind.BOOLEAN         | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.BOOLEAN         | RenderIntent.MARKDOWN || RESOLVED_MARKDOWN
        ScalarKind.NUMBER          | null                  || RESOLVED_TEXT
        ScalarKind.NUMBER          | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.NUMBER          | RenderIntent.MARKDOWN || RESOLVED_MARKDOWN
        ScalarKind.DATE            | null                  || RESOLVED_TEXT
        ScalarKind.DATE            | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.DATE            | RenderIntent.MARKDOWN || RESOLVED_MARKDOWN
        ScalarKind.INSTANT         | null                  || RESOLVED_TEXT
        ScalarKind.INSTANT         | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.INSTANT         | RenderIntent.MARKDOWN || RESOLVED_MARKDOWN
        ScalarKind.SCALAR_TEXT     | null                  || RESOLVED_TEXT
        ScalarKind.SCALAR_TEXT     | RenderIntent.TEXT     || RESOLVED_TEXT
        ScalarKind.SCALAR_TEXT     | RenderIntent.MARKDOWN || RESOLVED_MARKDOWN
    }

    def "rejects a null scalar kind without logging a refusal under #policy"() {
        given:
        def log = new LogbackRefusalLog(MarkdownRefusal)

        when:
        Renderings.resolve(null, Optional.empty(), policy)

        then:
        thrown(NullPointerException)
        log.events().isEmpty()

        cleanup:
        log?.close()

        where:
        policy << IntentPolicy.values().toList()
    }
}
