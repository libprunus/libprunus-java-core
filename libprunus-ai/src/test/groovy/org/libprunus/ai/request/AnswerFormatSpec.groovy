package org.libprunus.ai.request

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.schema.Strictness
import org.libprunus.json.JsonObject
import spock.lang.Specification

class AnswerFormatSpec extends Specification {
    def "the #kind answer format refuses a missing #subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        kind.create(schema, strictness)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        kind        | schema             | strictness        || subject                    | message
        Kind.TEXT   | null               | null              || 'answer schema'            | 'Answer schema is required'
        Kind.SCHEMA | null               | Strictness.STRICT || 'answer schema'            | 'Answer schema is required'
        Kind.SCHEMA | new JsonObject([]) | null              || 'answer schema strictness' | 'Answer schema strictness is required'
    }

    private enum Kind {
        TEXT, SCHEMA

        AnswerFormat create(schema, strictness) {
            switch (this) {
                case TEXT -> new AnswerFormat.JsonText(schema)
                case SCHEMA -> new AnswerFormat.JsonSchema(schema, strictness)
            }
        }
    }
}
