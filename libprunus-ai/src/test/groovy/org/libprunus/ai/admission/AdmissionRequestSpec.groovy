package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.admissionBuilder
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.identity.fixture.IdentityTestData.destination
import static org.libprunus.ai.identity.fixture.IdentityTestData.model
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate

import java.lang.reflect.Modifier
import java.time.Instant
import org.libprunus.ai.identity.BatchStageId
import spock.lang.Specification

class AdmissionRequestSpec extends Specification {
    def "a request retains its operation, destination and model when optional fields are omitted"() {
        given:
        def expectedDestination = destination()
        def expectedModel = model()
        def builder = admissionBuilder([destination: expectedDestination, model: expectedModel])

        when:
        def request = builder.build()

        then:
        verifyAll {
            request.operation() == AdmissionOperation.SINGLE
            request.destination() == expectedDestination
            request.model() == expectedModel
            request.stage().isEmpty()
            request.slot().isEmpty()
            request.notAfter().isEmpty()
        }
    }

    def "a request retains the supplied stage, slot and absolute deadline"() {
        given:
        def stage = new BatchStageId('paper-kite-stage')
        def selected = slotCandidate()
        def deadline = Instant.EPOCH
        def builder = admissionBuilder([stage: stage, slot: selected, notAfter: deadline])

        when:
        def request = builder.build()

        then:
        verifyAll {
            request.stage() == Optional.of(stage)
            request.slot() == Optional.of(selected)
            request.notAfter() == Optional.of(deadline)
        }
    }

    def "build requires #missing before exposing an admission request"() {
        given:
        def builder = admissionBuilder([:], [missing] as Set)

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == message
        }

        where:
        missing << requiredFields()
        message = [
            operation: 'Operation is required',
            destination: 'Destination is required',
            model: 'Model is required'
        ][missing]
    }

    def "a spent builder refuses a second admission request"() {
        given:
        def builder = spentBuilder(admissionBuilder())

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    private static List<String> requiredFields() {
        def accessors = AdmissionRequest.methods.findAll {
            !Modifier.isStatic(it.modifiers) && it.parameterCount == 0
        }.collectEntries { [(it.name): it.returnType] }
        AdmissionRequest.Builder.methods.findAll {
            !Modifier.isStatic(it.modifiers) && it.parameterCount == 1 &&
                it.returnType == AdmissionRequest.Builder && it.parameterTypes[0] == accessors[it.name]
        }*.name.sort()
    }

    def "configured admission stage retains the inclusive #cap unit limit"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * cap

        when:
        def value = AdmissionRequest.builder().operation(AdmissionOperation.SINGLE)
                .destination(destination()).model(model()).stage(new BatchStageId(text, bounds)).build()

        then:
        value.stage().orElseThrow().text() == text

        where:
        cap << [32, 257]
    }

    def "configured admission stage refuses the first unit over #cap"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * (cap + 1)

        when:
        new BatchStageId(text, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'

        where:
        cap << [32, 257]
    }
}
