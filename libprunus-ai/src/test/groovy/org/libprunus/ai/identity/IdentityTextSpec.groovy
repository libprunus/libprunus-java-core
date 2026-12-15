package org.libprunus.ai.identity

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.unrestrictedIdentifiers

import org.libprunus.ai.catalog.RegionId
import org.libprunus.ai.identity.fixture.ExternalIdentity
import org.libprunus.ai.identity.fixture.IdentityContracts
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class IdentityTextSpec extends Specification {

    private static final String UNCHANGED_TEXT = '  Sample/雪_7  '
    private static final String SPACE_ONLY_TEXT = ' '
    def "constructing #identityType.simpleName with #scenario preserves the non-empty text verbatim"() {
        given:
        def bounds = unrestrictedIdentifiers()

        when:
        def identity = IdentityContracts.create(identityType, input, bounds)

        then:
        IdentityContracts.rawValue(identity) == input

        where:
        [identityType, [scenario, input]] << [IdentityContracts.genericTypes(), verbatimSamples()].combinations()
    }

    def "constructing #identityType.simpleName with #scenario refuses the text under the default alphabet"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        identityType.metaClass.invokeConstructor([input] as Object[])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Registered identifier must use visible ASCII'
        log.assertEvents([[RefusalRule.INVALID_SYNTAX.label(), IdentityContracts.contract(identityType).subject()]])

        cleanup:
        log?.close()

        where:
        [identityType, [scenario, input]] << [IdentityContracts.registeredTypes(), verbatimSamples()].combinations()
    }

    def "constructing #identityType.simpleName with #scenario keeps a provider name under the default alphabet"() {
        when:
        def identity = identityType.metaClass.invokeConstructor([input] as Object[])

        then:
        IdentityContracts.rawValue(identity) == input

        where:
        [identityType, [scenario, input]] << [IdentityContracts.providerTypes(), verbatimSamples()].combinations()
    }

    def "constructing #identityType.simpleName refuses empty text with the identifier diagnostic"() {
        when:
        identityType.metaClass.invokeConstructor([''] as Object[])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == (identityType == RegionId ? 'Invalid region' : 'Invalid registered identifier')

        where:
        identityType << IdentityContracts.types()
    }

    def "constructing #identityType.simpleName refuses a missing value with its exact message and logged subject"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        identityType.metaClass.invokeConstructor([null] as Object[])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        identityType << IdentityContracts.types()
        subject = IdentityContracts.contract(identityType).subject()
        message = IdentityContracts.contract(identityType).requiredMessage()
    }

    def "different identity classes with the same text compare unequal in both directions"() {
        given:
        def bounds = unrestrictedIdentifiers()
        def key = new ModelKey(UNCHANGED_TEXT, bounds)
        def revision = new ModelRevision(UNCHANGED_TEXT, bounds)

        when:
        def keyMatches = key.equals(revision)
        def revisionMatches = revision.equals(key)

        then:
        verifyAll {
            !keyMatches
            !revisionMatches
        }
    }

    def "#type.simpleName renders its class with the expected visibility of its text"() {
        given:
        def value = IdentityContracts.create(type, sample, unrestrictedIdentifiers())

        when:
        def rendering = value.toString()

        then:
        rendering == expected

        where:
        type << IdentityContracts.types()
        sample = type == RegionId ? 'North-2' : UNCHANGED_TEXT
        expected = IdentityContracts.contract(type).rendering(type, sample)
    }

    def "a custom redacted subclass conceals its text and compares only within its concrete class"() {
        given:
        def bounds = unrestrictedIdentifiers()
        def value = new ExternalIdentity(UNCHANGED_TEXT, bounds)
        def peer = new ExternalIdentity(UNCHANGED_TEXT, bounds)
        def libraryValue = new ModelKey(UNCHANGED_TEXT, bounds)

        when:
        def rendering = value.toString()

        then:
        verifyAll {
            rendering == 'ExternalIdentity'
            value.text() == UNCHANGED_TEXT
            value.equals(peer)
            peer.equals(value)
            value.hashCode() == peer.hashCode()
            !value.equals(libraryValue)
            !libraryValue.equals(value)
        }
    }

    def "a custom printed subclass renders the text verbatim"() {
        given:
        def value = new ExternalIdentity.Printed(UNCHANGED_TEXT, unrestrictedIdentifiers())

        when:
        def rendering = value.toString()

        then:
        rendering == "Printed[text=${UNCHANGED_TEXT}]"
    }

    def "a custom #type.simpleName identity inherits the visible-ASCII default"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        type.metaClass.invokeConstructor([UNCHANGED_TEXT] as Object[])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Registered identifier must use visible ASCII'
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), subject, UNCHANGED_TEXT)

        cleanup:
        log?.close()

        where:
        type                     || subject
        ExternalIdentity         || 'external identity'
        ExternalIdentity.Printed || 'printed external identity'
    }

    private static List<List<String>> verbatimSamples() {
        [
            ['surrounding spaces and mixed characters', UNCHANGED_TEXT],
            ['a single space', SPACE_ONLY_TEXT]
        ]
    }
}
