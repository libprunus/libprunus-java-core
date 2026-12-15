package org.libprunus.ai.wire

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withHeaderFieldBytes
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_HIGH_SURROGATE
import static org.libprunus.ai.wire.fixture.WireTestData.header

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class HeaderSpec extends Specification {
    private static final int DEFAULT_CAP = 32_768
    private static final int LOWERED_CAP = 16

    def "header preserves the exact token spelling and allowed value"() {
        when:
        def header = header('X-Item!_~', value)

        then:
        header.name() == 'X-Item!_~'
        header.value() == value

        where:
        value << ['a  b\tc', '!~', '']
    }

    def "HTTP field names use their grammar under #alphabet registered keys"() {
        given:
        def bounds = org.libprunus.ai.construction.ConstructionBounds.builder()
            .identifierAlphabet(alphabet).build()
        def builder = Header.builder(bounds).name('X-Kite').value('allowed')
        def log = new RefusalLogCapture(Header.packageName)

        when:
        builder.name('X-Café')

        then:
        thrown(IllegalArgumentException)
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), 'header name')
        builder.build().name() == 'X-Kite'

        cleanup:
        log?.close()

        where:
        alphabet << org.libprunus.ai.construction.ConstructionBounds.IdentifierAlphabet.values()
    }

    def "the #profile header cap accepts #cap ASCII bytes in #field without a refusal"() {
        given:
        def builder = profile.builder().name('X-Good').value('yes')
        def input = 'a'.repeat(cap)
        def name = field == Field.NAME ? input : 'X-Good'
        def value = field == Field.VALUE ? input : 'yes'
        def log = new RefusalLogCapture(Header.packageName)

        when:
        field.set(builder, input)

        then:
        verifyAll {
            boolean nameMatches = builder.@name == name
            boolean valueMatches = builder.@value == value
            nameMatches
            valueMatches
            log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        [profile, field] << [Profile.values().toList(), Field.values().toList()].combinations()
        cap = profile.cap
    }

    def "the #profile cap refuses #sample one UTF-8 byte over the #subject limit before replacing either field"() {
        given:
        def builder = profile.builder().name('X-Good').value('yes')
        def input = overCapInput(profile, field, sample, probe)
        assert input.getBytes(UTF_8).length == profile.cap + 1
        assert sample != BoundaryInput.MULTIBYTE || input.length() <= profile.cap
        def log = new RefusalLogCapture(Header.packageName)

        when:
        field.set(builder, input)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            builder.@name == 'X-Good'
            builder.@value == 'yes'
            !builder.@lifecycle.@spent
            log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), subject, probe)
        }

        cleanup:
        log?.close()

        where:
        profile                    | field       | sample                      | probe                        || subject        | message
        Profile.DEFAULT            | Field.NAME  | BoundaryInput.ASCII         | PROBE                        || 'header name'  | 'Header name exceeds the byte limit'
        Profile.DEFAULT            | Field.VALUE | BoundaryInput.ASCII         | PROBE                        || 'header value' | 'Header value exceeds the byte limit'
        Profile.CONFIGURED_DEFAULT | Field.NAME  | BoundaryInput.ASCII         | PROBE                        || 'header name'  | 'Header name exceeds the byte limit'
        Profile.CONFIGURED_DEFAULT | Field.VALUE | BoundaryInput.ASCII         | PROBE                        || 'header value' | 'Header value exceeds the byte limit'
        Profile.LOWERED            | Field.NAME  | BoundaryInput.ASCII         | 'x'.repeat(LOWERED_CAP + 1)    || 'header name'  | 'Header name exceeds the byte limit'
        Profile.LOWERED            | Field.VALUE | BoundaryInput.ASCII         | 'x'.repeat(LOWERED_CAP + 1)    || 'header value' | 'Header value exceeds the byte limit'
        Profile.RAISED             | Field.NAME  | BoundaryInput.ASCII         | PROBE                        || 'header name'  | 'Header name exceeds the byte limit'
        Profile.RAISED             | Field.VALUE | BoundaryInput.ASCII         | PROBE                        || 'header value' | 'Header value exceeds the byte limit'
        Profile.LOWERED            | Field.NAME  | BoundaryInput.INVALID_ASCII | 'x'.repeat(LOWERED_CAP)        || 'header name'  | 'Header name exceeds the byte limit'
        Profile.LOWERED            | Field.VALUE | BoundaryInput.INVALID_ASCII | 'x'.repeat(LOWERED_CAP)        || 'header value' | 'Header value exceeds the byte limit'
        Profile.LOWERED            | Field.NAME  | BoundaryInput.MULTIBYTE     | 'éé'                         || 'header name'  | 'Header name exceeds the byte limit'
        Profile.LOWERED            | Field.VALUE | BoundaryInput.MULTIBYTE     | 'éé'                         || 'header value' | 'Header value exceeds the byte limit'
        Profile.DEFAULT            | Field.NAME  | BoundaryInput.MULTIBYTE     | PROBE                        || 'header name'  | 'Header name exceeds the byte limit'
        Profile.DEFAULT            | Field.VALUE | BoundaryInput.MULTIBYTE     | PROBE                        || 'header value' | 'Header value exceeds the byte limit'
    }

    def "the lowered cap classifies #scenario as syntax for the header #field before storing it"() {
        given:
        def builder = Profile.LOWERED.builder().name('X-Good').value('yes')
        def log = new RefusalLogCapture(Header.packageName)

        when:
        field.set(builder, input)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            builder.@name == 'X-Good'
            builder.@value == 'yes'
            !builder.@lifecycle.@spent
            log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), subject, probe)
        }

        cleanup:
        log?.close()

        where:
        field       | scenario                   | input                         | probe                   || subject        | message
        Field.NAME  | 'within-cap non-ASCII'     | 'é'.repeat(7)                 | 'éé'                    || 'header name'  | 'Invalid header name'
        Field.VALUE | 'within-cap non-ASCII'     | 'é'.repeat(7)                 | 'éé'                    || 'header value' | 'Invalid header value'
        Field.NAME  | 'within-cap unpaired unit' | 'x' + UNPAIRED_HIGH_SURROGATE | UNPAIRED_HIGH_SURROGATE || 'header name'  | 'Invalid header name'
        Field.VALUE | 'within-cap unpaired unit' | 'x' + UNPAIRED_HIGH_SURROGATE | UNPAIRED_HIGH_SURROGATE || 'header value' | 'Invalid header value'
    }

    def "invalid field name #name cannot replace the builder's existing valid name"() {
        given:
        def builder = Header.builder().name('X-Good').value('yes')

        when:
        builder.name(name)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid header name'
        builder.@name == 'X-Good'
        !builder.@lifecycle.@spent

        where:
        name << ['', 'a b', 'X:Bad', 'X/Bad', 'É', 'a\rb']
    }

    def "invalid field value cannot replace the builder's existing valid value"() {
        given:
        def builder = Header.builder().name('X-Good').value('yes')

        when:
        builder.value(value)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid header value'
        builder.@value == 'yes'
        !builder.@lifecycle.@spent

        where:
        value << ['a\r\nb', 'a\u0000b', 'a\u007fb', 'café', ' a', 'a ', '\ta', 'a\t']
    }

    def "header refuses #scenario with one sanitized DEBUG event and retains its valid fields"() {
        given:
        def log = new RefusalLogCapture(Header.packageName)
        def builder = Header.builder().name('X-Good').value(PROBE)

        when:
        field.set(builder, input)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        builder.@name == 'X-Good'
        builder.@value == PROBE
        !builder.@lifecycle.@spent
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario        | field   | input                || message | rule | subject
        'invalid name'  | Field.NAME  | PROBE + ':bad'      || 'Invalid header name' | RefusalRule.INVALID_SYNTAX | 'header name'
        'invalid value' | Field.VALUE | PROBE + '\r\nextra' || 'Invalid header value' | RefusalRule.INVALID_SYNTAX | 'header value'
        'missing name'  | Field.NAME  | null                 || 'Header name is required' | RefusalRule.REQUIRED | 'header name'
        'missing value' | Field.VALUE | null                 || 'Header value is required' | RefusalRule.REQUIRED | 'header value'
    }

    def "header requires the missing #subject at build with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(Header.packageName)
        def builder = field == Field.NAME ? Header.builder().value(PROBE) : Header.builder().name('X-Good')

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        field       || subject        | message
        Field.NAME  || 'header name'  | 'Header name is required'
        Field.VALUE || 'header value' | 'Header value is required'
    }

    def "valid header preserves its value without a refusal event"() {
        given:
        def log = new RefusalLogCapture(Header.packageName)

        when:
        def accepted = header('X-Good', PROBE)

        then:
        accepted.name() == 'X-Good'
        accepted.value() == PROBE
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "header equality compares #scenario by value"() {
        given:
        def original = header('X-Trace', 'ready')

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario                 | compared                   || equal
        'independent equivalent' | header('X-Trace', 'ready') || true
        'name spelling'          | header('x-trace', 'ready') || false
        'value'                  | header('X-Trace', 'queued') || false
        'null'                   | null                        || false
    }
    private static String overCapInput(Profile profile, Field field, BoundaryInput sample, String probe) {
        int byteCount = profile.cap + 1
        switch (sample) {
            case BoundaryInput.ASCII -> probe.padRight(byteCount, 'x')
            case BoundaryInput.INVALID_ASCII -> (field == Field.NAME ? ':' : '\r') + probe.padRight(profile.cap, 'x')
            case BoundaryInput.MULTIBYTE -> {
                def prefix = profile == Profile.LOWERED ? 'x' : probe
                def unit = 'é'
                int unitBytes = unit.getBytes(UTF_8).length
                int units = (byteCount - prefix.length()).intdiv(unitBytes)
                yield prefix.padRight(byteCount - units * unitBytes, 'x') + unit.repeat(units)
            }
        }
    }

    private enum BoundaryInput {
        ASCII, INVALID_ASCII, MULTIBYTE
    }

    private enum Profile {
        DEFAULT(DEFAULT_CAP),
        CONFIGURED_DEFAULT(DEFAULT_CAP),
        LOWERED(LOWERED_CAP),
        RAISED(DEFAULT_CAP + 1)

        final int cap

        Profile(int cap) {
            this.cap = cap
        }

        Header.Builder builder() {
            switch (this) {
                case DEFAULT -> Header.builder()
                case CONFIGURED_DEFAULT -> Header.builder(PROFILE)
                case LOWERED, RAISED -> Header.builder(withHeaderFieldBytes(cap))
            }
        }
    }

    private enum Field {
        NAME, VALUE

        void set(Header.Builder builder, String value) {
            switch (this) {
                case NAME:
                    builder.name(value)
                    return
                case VALUE:
                    builder.value(value)
                    return
            }
            throw new AssertionError(this)
        }
    }
}
