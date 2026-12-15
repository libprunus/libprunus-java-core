package org.libprunus.ai.identity

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.unrestrictedIdentifiers
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.fixture.IdentityContracts
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class IdentityBoundsIntegrationSpec extends Specification {
    private static final int DEFAULT_LIMIT = 256
    private static final List<Integer> LIMITS = [DEFAULT_LIMIT, 32, 257].asImmutable()

    def "#kind accepts exactly #limit UTF-16 units under the unrestricted alphabet and retains equality"() {
        given:
        def text = identifierAtLimit(limit)
        def changed = 'm' + text.substring(1)
        def bounds = unrestrictedIdentifiers(limit)
        def equivalent = IdentityContracts.create(kind, text, bounds)
        def different = IdentityContracts.create(kind, changed, bounds)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        def value = IdentityContracts.create(kind, text, bounds)

        then:
        verifyAll {
            IdentityContracts.rawValue(value) == text
            value.equals(equivalent)
            equivalent.equals(value)
            value.hashCode() == equivalent.hashCode()
            !value.equals(different)
            !value.equals(null)
            log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        [kind, limit] << [IdentityContracts.genericTypes(), LIMITS].combinations()
    }

    def "#kind rejects the same #limit UTF-16 units under the default alphabet"() {
        given:
        def text = identifierAtLimit(limit)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        create(profile, kind, text, limit)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Registered identifier must use visible ASCII'
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), IdentityContracts.contract(kind).subject(), text)

        cleanup:
        log?.close()

        where:
        [kind, [profile, limit]] << [IdentityContracts.registeredTypes(),
            [[ConstructionEntryPoint.DEFAULT, DEFAULT_LIMIT], [ConstructionEntryPoint.CONFIGURED, 32], [ConstructionEntryPoint.CONFIGURED, 257]]].combinations()
    }

    def "#kind preserves provider spelling under the default alphabet at #limit UTF-16 units"() {
        given:
        def text = identifierAtLimit(limit)

        when:
        def supplied = create(profile, kind, text, limit)

        then:
        IdentityContracts.rawValue(supplied) == text

        where:
        [kind, [profile, limit]] << [IdentityContracts.providerTypes(),
            [[ConstructionEntryPoint.DEFAULT, DEFAULT_LIMIT], [ConstructionEntryPoint.CONFIGURED, 32], [ConstructionEntryPoint.CONFIGURED, 257]]].combinations()
    }

    private static String identifierAtLimit(int limit) {
        'n' * (limit - 2) + '🪁'
    }

    def "#kind refuses #scenario at construction with its own sanitized subject"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        create(profile, kind, text, configuredLimit)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid registered identifier'
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        [kind, row] << [IdentityContracts.genericTypes(), [
            ['the default limit plus one', ConstructionEntryPoint.DEFAULT, 256, PROBE + 'n' * (257 - PROBE.length()), RefusalRule.UTF16_LENGTH_LIMIT],
            ['the lowered limit plus one', ConstructionEntryPoint.CONFIGURED, 32, PROBE + 'n' * (33 - PROBE.length()), RefusalRule.UTF16_LENGTH_LIMIT],
            ['the raised limit plus one', ConstructionEntryPoint.CONFIGURED, 257, PROBE + 'n' * (258 - PROBE.length()), RefusalRule.UTF16_LENGTH_LIMIT],
            ['empty text', ConstructionEntryPoint.DEFAULT, 256, '', RefusalRule.NONEMPTY_WELL_FORMED_TEXT],
            ['an unpaired surrogate', ConstructionEntryPoint.DEFAULT, 256, PROBE + String.valueOf((char) 0xD800), RefusalRule.NONEMPTY_WELL_FORMED_TEXT]
        ]].combinations()
        (scenario, profile, configuredLimit, text, rule) = row
        subject = IdentityContracts.contract(kind).subject()
    }

    private static Object create(ConstructionEntryPoint entry, Class<?> type, String text, int limit) {
        entry.invoke(
            { type.metaClass.invokeConstructor([text] as Object[]) },
            { IdentityContracts.create(type, text, withIdentifierLength(limit)) }
        )
    }
}
