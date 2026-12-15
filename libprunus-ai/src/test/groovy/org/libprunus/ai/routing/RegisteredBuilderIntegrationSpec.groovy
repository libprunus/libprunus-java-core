package org.libprunus.ai.routing

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withSlotCandidatesAndExclusiveLimits
import static org.libprunus.ai.routing.fixture.RoutingTestData.exclusiveLimit
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotRegistrationBuilder
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyBuilder
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableMap
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableSet

import java.lang.reflect.Modifier
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import spock.lang.Specification

class RegisteredBuilderIntegrationSpec extends Specification {

    def "oversized #field is refused before traversal for #profile and leaves the previous builder value intact"() {
        given:
        def builder = target.validBuilder(construction, bounds)
        def previous = target.expectedCollection()

        when:
        target.setCollection(builder, oversized)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message

        def retained = target.retainedCollection(builder)
        retained.size() == 1
        retained == previous

        where:
        [[target, field, message], [profile, construction, candidateCap, limitCap]] << [
            [[Target.REGISTERED_CANDIDATES, 'candidates', 'Too many slot candidates'],
             [Target.REGISTERED_LIMITS, 'exclusiveLimits', 'Too many exclusive limits'],
             [Target.TOPOLOGY_CANDIDATES, 'candidates', 'Too many slot candidates']],
            [['default', ConstructionEntryPoint.DEFAULT, 1_024, 1_024],
             ['smaller', ConstructionEntryPoint.CONFIGURED, 2, 3],
             ['larger', ConstructionEntryPoint.CONFIGURED, 1_026, 1_025]]
        ].combinations()
        bounds = withSlotCandidatesAndExclusiveLimits(candidateCap, limitCap)
        oversized = target.oversized(bounds)
    }

    def "omitting #field from an otherwise valid #target builder reports the missing field"() {
        given:
        def builder = target.without(field)

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == message
        }

        where:
        [target, field, message] << omissionCases()
    }

    private static List<String> builderFields(Class<?> builderType) {
        builderType.methods.findAll {
            !Modifier.isStatic(it.modifiers) && it.parameterCount == 1 && it.returnType == builderType
        }*.name.sort()
    }

    private static List<List> omissionCases() {
        def rows = [
            [Target.TOPOLOGY_CANDIDATES, 'registration', 'Slot registration is required'],
            [Target.TOPOLOGY_CANDIDATES, 'mode', 'Slot mode is required'],
            [Target.TOPOLOGY_CANDIDATES, 'candidates', 'Slot candidates are required'],
            [Target.REGISTERED_LIMITS, 'candidates', 'Slot candidates are required'],
            [Target.REGISTERED_LIMITS, 'exclusiveLimits', 'Exclusive limits are required']
        ]
        def discovered = [
            [Target.TOPOLOGY_CANDIDATES, SlotTopology.Builder],
            [Target.REGISTERED_LIMITS, SlotRegistration.Builder]
        ].collectMany { target, type ->
            builderFields(type).collect { field -> [target, field] }
        }
        assert !discovered.isEmpty()
        assert rows.size() == discovered.size()
        assert rows.collect { target, field, message -> [target, field] }.toSet() == discovered.toSet()
        rows
    }

    private enum Target {
        REGISTERED_CANDIDATES, REGISTERED_LIMITS, TOPOLOGY_CANDIDATES

        Object validBuilder(ConstructionEntryPoint entry, ConstructionBounds bounds) {
            withoutFields(Set.of(), entry, bounds)
        }

        Object without(String field) {
            withoutFields(Set.of(field))
        }

        private Object withoutFields(Set<String> omitted, ConstructionEntryPoint entry = ConstructionEntryPoint.DEFAULT,
                                                 ConstructionBounds bounds = ConstructionBounds.PROFILE) {
            switch (this) {
                case REGISTERED_CANDIDATES:
                case REGISTERED_LIMITS:
                    return slotRegistrationBuilder([:], omitted, entry, bounds)
                case TOPOLOGY_CANDIDATES:
                    return topologyBuilder([:], omitted, entry, bounds)
            }
            throw new AssertionError(this)
        }

        Object oversized(ConstructionBounds bounds) {
            switch (this) {
                case REGISTERED_CANDIDATES:
                    return unreadableSet(bounds.slotCandidates() + 1)
                case REGISTERED_LIMITS:
                    return unreadableMap(bounds.exclusiveLimits() + 1)
                case TOPOLOGY_CANDIDATES:
                    return unreadableList(bounds.slotCandidates() + 1)
            }
            throw new AssertionError(this)
        }

        void setCollection(Object builder, Object value) {
            switch (this) {
                case REGISTERED_CANDIDATES:
                case TOPOLOGY_CANDIDATES:
                    builder.candidates(value)
                    return
                case REGISTERED_LIMITS:
                    builder.exclusiveLimits(value)
                    return
            }
            throw new AssertionError(this)
        }

        Object retainedCollection(Object builder) {
            switch (this) {
                case REGISTERED_CANDIDATES:
                case TOPOLOGY_CANDIDATES:
                    return builder.@candidates.orElseThrow()
                case REGISTERED_LIMITS:
                    return builder.@exclusiveLimits.orElseThrow()
            }
            throw new AssertionError(this)
        }

        Object expectedCollection() {
            def candidate = slotCandidate()
            switch (this) {
                case REGISTERED_CANDIDATES:
                    return Set.of(candidate)
                case TOPOLOGY_CANDIDATES:
                    return List.of(candidate)
                case REGISTERED_LIMITS:
                    return Map.of(candidate.physical(), exclusiveLimit())
            }
            throw new AssertionError(this)
        }
    }
}
