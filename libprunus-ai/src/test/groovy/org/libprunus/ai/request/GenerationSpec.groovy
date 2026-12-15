package org.libprunus.ai.request

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.request.fixture.RequestTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.request.fixture.RequestTestData.generationBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.mediaBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.utf8
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.schema.Strictness
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonString
import spock.lang.Specification

class GenerationSpec extends Specification {
    private enum InputList {
        VERSION_CONTEXT('versionContext'),
        MEDIA('media'),
        SHARED('shared'),
        TURN('turn')

        final String accessor

        InputList(String accessor) {
            this.accessor = accessor
        }

        List retained(Generation generation) {
            switch (this) {
                case VERSION_CONTEXT: return generation.versionContext()
                case MEDIA: return generation.media()
                case SHARED: return generation.shared()
                case TURN: return generation.turn()
            }
            throw new AssertionError(this)
        }
    }

    def "building without run instructions leaves the run instruction block absent"() {
        given:
        def builder = generationBuilder()

        when:
        def generation = builder.build()

        then:
        generation.runInstructions().isEmpty()
    }

    def "building with run instructions retains the supplied block verbatim"() {
        given:
        def block = new RunInstructions(utf8('Use café names.\r\n'))

        when:
        def present = generationBuilder(runInstructions: block).build()

        then:
        verifyAll {
            present.runInstructions() == Optional.of(block)
            present.runInstructions().orElseThrow().utf8() == utf8('Use café names.\r\n')
        }
    }

    def "retains the caller's chosen #format answer format"() {
        when:
        def generation = generationBuilder(format: format).build()

        then:
        generation.format() == format

        where:
        format << [new AnswerFormat.Text(), new AnswerFormat.JsonObject(),
            new AnswerFormat.JsonText(new JsonObject([])),
            new AnswerFormat.JsonSchema(new JsonObject([]), Strictness.STRICT)]
    }

    def "refuses missing #subject at the generation entry"() {
        given:
        def log = new RefusalLogCapture()

        when:
        generationBuilder([(field): null]).build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        field            || subject            | message
        'instruction'    || 'instruction'      | 'Instruction is required'
        'versionContext' || 'version context'  | 'Version context is required'
        'media'          || 'media'             | 'Media is required'
        'runInstructions'|| 'run instructions' | 'Run instructions are required'
        'shared'         || 'shared'            | 'Shared is required'
        'turn'           || 'turn'              | 'Turn is required'
        'history'        || 'history'           | 'History is required'
        'format'         || 'format'            | 'Format is required'
        'tools'          || 'tools'             | 'Tools are required'
        'search'         || 'search'            | 'Search is required'
        'reasoning'      || 'reasoning'         | 'Reasoning is required'
    }

    def "generation logs a missing entry in #collection without changing the caller list"() {
        given:
        def supplied = [null]
        def builder = generationBuilder([(collection.accessor): supplied])
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        thrown(NullPointerException)
        log.assertRefusal(RefusalRule.REQUIRED_ENTRY_MISSING.label(), subject)
        supplied == [null]

        cleanup:
        log?.close()

        where:
        collection                || subject
        InputList.VERSION_CONTEXT || 'version context'
        InputList.MEDIA           || 'media'
        InputList.SHARED          || 'shared'
        InputList.TURN            || 'turn'
    }

    def "owns #collection in input order at the item limit"() {
        given:
        def bounds = withItems(cap)
        def field = collection.accessor
        def supplied = items(collection, cap)
        def expected = List.copyOf(supplied)

        when:
        def generation = generationBuilder([(field): supplied], construction, bounds).build()
        supplied.clear()
        def retained = collection.retained(generation)

        then:
        verifyAll {
            retained.size() == cap
            ((0..<cap).every { retained[it] == expected[it] })
        }

        where:
        [[construction, cap], collection] << [[[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, MAXIMUM_ITEMS + 1]], InputList.values().toList()].combinations()
    }

    def "rejects removal from #collection at the item limit"() {
        given:
        def field = collection.accessor
        def supplied = items(collection, MAXIMUM_ITEMS)
        def generation = generationBuilder([(field): supplied]).build()
        def retained = collection.retained(generation)

        when:
        retained.remove(0)

        then:
        thrown(UnsupportedOperationException)
        collection.retained(generation).size() == MAXIMUM_ITEMS
        collection.retained(generation) == supplied

        where:
        collection << InputList.values()
    }

    def "rejects the first #collection input over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def supplied = unreadableList(cap + 1)
        def builder = generationBuilder([(collection.accessor): supplied], construction, bounds)

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'

        where:
        [[construction, cap], collection] << [[[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, MAXIMUM_ITEMS + 1]], InputList.values().toList()].combinations()
    }

    def "accepts positive output token maxima at either int edge"() {
        given:
        int maximum = tokens

        when:
        def generation = generationBuilder(maximumOutputTokens: maximum).build()

        then:
        generation.maximumOutputTokens() == maximum

        where:
        tokens << [1, Integer.MAX_VALUE]
    }

    def "rejects a nonpositive output token maximum"() {
        given:

        when:
        generationBuilder(maximumOutputTokens: tokens).build()

        then:
        def refusal = thrown(exception)
        refusal.message == 'Maximum output tokens must be positive'

        where:
        tokens || exception
        0      || IllegalArgumentException
        -1     || IllegalArgumentException
    }

    def "building a generation request retains its maximum output tokens"() {
        given:
        def builder = generationBuilder(maximumOutputTokens: 2)

        when:
        def first = builder.build()

        then:
        first.maximumOutputTokens() == 2
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(generationBuilder(maximumOutputTokens: 2))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    private static List<?> items(InputList collection, int count) {
        if (collection == InputList.MEDIA) {
            def media = mediaBuilder().build()
            return new ArrayList<>(Collections.nCopies(count, media))
        }
        (0..<count).collect { new NamedValue('kite-' + it, new JsonString('color-' + it)) }
    }
}
