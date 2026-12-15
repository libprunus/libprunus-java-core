package org.libprunus.ai.construction

import org.libprunus.ai.catalog.ToolNameInput
import org.libprunus.ai.cost.PriceMatch
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.protocol.ProtocolCompiler
import org.libprunus.ai.request.InstructionVersion
import org.libprunus.ai.usage.UsageNormalizer
import org.libprunus.ai.wire.Header
import org.libprunus.ai.wire.ReceiveBoundary
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class BuilderLifecycleSpec extends Specification {

    def "missing bounds for #owner use plural agreement and the default log channel"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)
        def wire = new RefusalLogCapture(ReceiveBoundary.packageName)

        when:
        constructWithoutBounds(owner)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Construction bounds are required'
            log.assertRefusal(RefusalRule.REQUIRED.label(), 'construction bounds')
            wire.events.isEmpty()
        }

        cleanup:
        log?.close()
        wire?.close()

        where:
        owner << BoundsOwner.values()
    }

    def "a supplied Optional returns its value without a refusal"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)
        def value = new Object()

        when:
        def supplied = BuilderLifecycle.requireValue(Optional.of(value), 'selection', Validation.DEFAULT, 'Selection must be provided')

        then:
        supplied == value
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "an empty Optional emits one required refusal with the caller message"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        BuilderLifecycle.requireValue(Optional.empty(), 'selection', Validation.DEFAULT, 'Selection must be provided')

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Selection must be provided'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'selection')

        cleanup:
        log?.close()
    }

    def "a false required predicate emits one refusal to the selected logger"() {
        given:
        def validation = Validation.WIRE
        def selected = new RefusalLogCapture(ReceiveBoundary.packageName)
        def fallback = new RefusalLogCapture(RuleRefusal)

        when:
        BuilderLifecycle.require(false, 'selection', validation, 'Selection must be provided')

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Selection must be provided'
        selected.assertRefusal(RefusalRule.REQUIRED.label(), 'selection')
        fallback.events.isEmpty()

        cleanup:
        selected?.close()
        fallback?.close()
    }

    private static Object constructWithoutBounds(BoundsOwner owner) {
        switch (owner) {
            case BoundsOwner.HEADER -> Header.builder(null)
            case BoundsOwner.PRICE_MATCH -> PriceMatch.builder(null)
            case BoundsOwner.INSTRUCTION_VERSION -> new InstructionVersion('guide/1', null)
            case BoundsOwner.PROTOCOL_COMPILATION -> ProtocolCompiler.compile([], [], null)
            case BoundsOwner.USAGE_NORMALIZATION -> UsageNormalizer.builder(null)
            case BoundsOwner.TOOL_NAME_INPUT -> new ToolNameInput('read-kite', Bytes.copyOf(new byte[32]), null)
        }
    }

    private enum BoundsOwner {
        HEADER, PRICE_MATCH, INSTRUCTION_VERSION, PROTOCOL_COMPILATION, USAGE_NORMALIZATION, TOOL_NAME_INPUT
    }
}
