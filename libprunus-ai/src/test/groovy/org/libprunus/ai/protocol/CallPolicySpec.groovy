package org.libprunus.ai.protocol

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.protocol.CallPolicy.Presence.OPTIONAL
import static org.libprunus.ai.protocol.CallPolicy.Presence.REQUIRED
import static org.libprunus.ai.protocol.fixture.CallPolicyTestData.originalAttempt

import java.util.function.BiConsumer
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.protocol.fixture.CallPolicyTestData.Field
import org.libprunus.ai.protocol.fixture.CallPolicyTestData.Policy
import org.libprunus.ai.wire.Header
import spock.lang.Specification

class CallPolicySpec extends Specification {
    private static final int FIELD_BYTES = 16

    def 'construction rejects #declaration before invoking the writer'() {
        given:
        def bounds = ConstructionBounds.builder().headerFieldBytes(FIELD_BYTES).build()
        def writes = []

        when:
        constructInvalid(declaration, bounds, writes)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            writes.empty
        }

        where:
        declaration                    || message
        InvalidDeclaration.OWNED_NAME  || 'Request header is owned by transport'
        InvalidDeclaration.NAME_SYNTAX || 'Invalid header name'
        InvalidDeclaration.NAME_LENGTH || 'Header name exceeds the byte limit'
        InvalidDeclaration.FIELD_COUNT || 'Call policy exceeds 64 fields'
    }

    def 'construction rejects a fixed header whose name is owned by transport'() {
        given:
        def header = Header.builder(PROFILE).name(OwnedName.AUTHORIZATION.headerName()).value('unused').build()
        def writes = []

        when:
        new Policy<String>(Field, PROFILE, { values, sink -> writes << values }, header)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Request header is owned by transport'
            writes.empty
        }
    }

    def 'construction rejects a fixed value accepted at its own byte limit but over the policy limit'() {
        given:
        def bounds = ConstructionBounds.builder().headerFieldBytes(FIELD_BYTES).build()
        def headerBounds = ConstructionBounds.builder().headerFieldBytes(FIELD_BYTES + 1).build()
        def header = Header.builder(headerBounds).name('X-Fixed')
            .value('x'.repeat(headerBounds.headerFieldBytes())).build()
        def writes = []
        Policy<String> policy = null

        when:
        policy = new Policy<String>(Field, bounds, { values, sink -> writes << values }, header)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Header value exceeds the byte limit'
            policy == null
            writes.empty
        }
    }

    def 'an enum of 64 fields accepts an empty required value at ordinal 63 and skips a null optional value'() {
        given:
        def policy = new BoundaryPolicy({ String value, CallPolicy.Sink<BoundaryField> sink ->
            sink.put(BoundaryField.FIRST, null)
            sink.put(BoundaryField.LAST, value)
        })
        def attempt = originalAttempt().callValues(policy, '').build()
        def sink = new RecordingSink()

        when:
        CallPolicy.apply(policy, sink, attempt)

        then:
        noExceptionThrown()
        verifyAll {
            sink.fields.size() == 1
            sink.fields == [[BoundaryField.LAST.headerName(), '']]
        }
    }

    def 'a put at ordinal zero leaves a required value at ordinal 63 missing when it is #presence'() {
        given:
        def policy = new BoundaryPolicy({ String value, CallPolicy.Sink<BoundaryField> sink ->
            sink.put(BoundaryField.FIRST, value)
            switch (presence) {
                case Missing.NULL -> sink.put(BoundaryField.LAST, null)
                case Missing.OMITTED -> { }
            }
        })
        def attempt = originalAttempt().callValues(policy, 'present').build()
        def sink = new RecordingSink()

        when:
        CallPolicy.apply(policy, sink, attempt)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Call policy value is required'
            sink.fields.size() == 1
            sink.fields == [[BoundaryField.FIRST.headerName(), 'present']]
        }

        where:
        presence << Missing.values()
    }

    def 'an invalid or oversized value is refused without adding a header'() {
        given:
        def bounds = ConstructionBounds.builder().headerFieldBytes(FIELD_BYTES).build()
        def policy = new Policy<String>(Field, bounds, { String policyValue, CallPolicy.Sink<Field> sink ->
            sink.put(Field.ACCOUNT, policyValue)
        })
        def attempt = originalAttempt().callValues(policy, value).build()
        def sink = new RecordingSink()

        when:
        CallPolicy.apply(policy, sink, attempt)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            sink.fields.empty
        }

        where:
        value                          || message
        'line\r\nbreak'               || 'Invalid header value'
        'x'.repeat(FIELD_BYTES + 1)     || 'Header value exceeds the byte limit'
    }

    def 'a later application without values still refuses the required field after an invalid or oversized value'() {
        given:
        def bounds = ConstructionBounds.builder().headerFieldBytes(FIELD_BYTES).build()
        def policy = new Policy<String>(Field, bounds, { String policyValue, CallPolicy.Sink<Field> sink ->
            sink.put(Field.ACCOUNT, policyValue)
        })
        def sink = new RecordingSink()
        try {
            CallPolicy.apply(policy, sink, originalAttempt().callValues(policy, value).build())
            throw new AssertionError('Expected the initial header value to be refused')
        } catch (IllegalArgumentException failure) {
            assert failure.message == message
        }
        def withoutValues = originalAttempt().build()

        when:
        CallPolicy.apply(policy, sink, withoutValues)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Call policy value is required'
            sink.fields.empty
        }

        where:
        value                          || message
        'line\r\nbreak'               || 'Invalid header value'
        'x'.repeat(FIELD_BYTES + 1)     || 'Header value exceeds the byte limit'
    }

    def 'offered values apply only to the registered policy instance when the registration is #registration'() {
        given:
        def offered = accountPolicy()
        def registered = switch (registration) {
            case Registration.MATCH -> offered
            case Registration.ABSENT -> null
            case Registration.OTHER -> accountPolicy()
        }
        def attempt = originalAttempt().callValues(offered, 'context').build()
        def sink = new RecordingSink()

        when:
        Throwable refusal = null
        try {
            CallPolicy.apply(registered, sink, attempt)
        } catch (IllegalArgumentException failure) {
            refusal = failure
        }

        then:
        verifyAll {
            refusal?.message == message
            fields.size() == fieldCount
            sink.fields.size() == fields.size()
            fieldCount > 0 || fields.empty
            fieldCount > 0 || sink.fields.empty
            sink.fields == fields
        }

        where:
        registration        || message                         | fieldCount | fields
        Registration.MATCH  || null                            | 1          | [[Field.ACCOUNT.headerName(), 'context']]
        Registration.ABSENT || 'Call policy is not registered' | 0          | []
        Registration.OTHER  || 'Call policy is not registered' | 0          | []
    }

    private static void constructInvalid(InvalidDeclaration declaration, ConstructionBounds bounds, List<String> writes) {
        switch (declaration) {
            case InvalidDeclaration.OWNED_NAME -> new CallPolicy<String, OwnedName>(OwnedName, bounds) {
                @Override
                protected void write(String value, CallPolicy.Sink<OwnedName> sink) { writes << value }
            }
            case InvalidDeclaration.NAME_SYNTAX -> new CallPolicy<String, InvalidName>(InvalidName, bounds) {
                @Override
                protected void write(String value, CallPolicy.Sink<InvalidName> sink) { writes << value }
            }
            case InvalidDeclaration.NAME_LENGTH -> new CallPolicy<String, LongName>(LongName, bounds) {
                @Override
                protected void write(String value, CallPolicy.Sink<LongName> sink) { writes << value }
            }
            case InvalidDeclaration.FIELD_COUNT -> new CallPolicy<String, TooManyFields>(TooManyFields, bounds) {
                @Override
                protected void write(String value, CallPolicy.Sink<TooManyFields> sink) { writes << value }
            }
        }
    }

    private static Policy<String> accountPolicy() {
        new Policy<String>(Field, PROFILE, { String value, CallPolicy.Sink<Field> sink ->
            sink.put(Field.ACCOUNT, value)
        })
    }

    private enum InvalidDeclaration { OWNED_NAME, NAME_SYNTAX, NAME_LENGTH, FIELD_COUNT }
    private enum Registration { MATCH, ABSENT, OTHER }
    private enum Missing { NULL, OMITTED }

    private static final class BoundaryPolicy extends CallPolicy<String, BoundaryField> {
        private final BiConsumer<String, CallPolicy.Sink<BoundaryField>> writer

        BoundaryPolicy(BiConsumer<String, CallPolicy.Sink<BoundaryField>> writer) {
            super(BoundaryField, PROFILE)
            this.writer = writer
        }

        @Override
        protected void write(String value, CallPolicy.Sink<BoundaryField> sink) {
            writer.accept(value, sink)
        }
    }

    private static final class RecordingSink extends CallPolicy.Sink<Enum<?>> {
        final List<List<String>> fields = []

        @Override
        protected void add(String name, String checkedValue) {
            fields << [name, checkedValue]
        }
    }

    private enum OwnedName implements CallPolicy.Field {
        AUTHORIZATION
        String headerName() { 'aUtHoRiZaTiOn' }
        CallPolicy.Presence presence() { OPTIONAL }
    }

    private enum InvalidName implements CallPolicy.Field {
        COLON
        String headerName() { 'X:Field' }
        CallPolicy.Presence presence() { OPTIONAL }
    }

    private enum LongName implements CallPolicy.Field {
        OVER_LIMIT
        String headerName() { 'x'.repeat(FIELD_BYTES + 1) }
        CallPolicy.Presence presence() { OPTIONAL }
    }

    private enum BoundaryField implements CallPolicy.Field {
        FIRST, F01, F02, F03, F04, F05, F06, F07,
        F08, F09, F10, F11, F12, F13, F14, F15,
        F16, F17, F18, F19, F20, F21, F22, F23,
        F24, F25, F26, F27, F28, F29, F30, F31,
        F32, F33, F34, F35, F36, F37, F38, F39,
        F40, F41, F42, F43, F44, F45, F46, F47,
        F48, F49, F50, F51, F52, F53, F54, F55,
        F56, F57, F58, F59, F60, F61, F62, LAST

        String headerName() { 'X-' + name() }
        CallPolicy.Presence presence() { this == LAST ? REQUIRED : OPTIONAL }
    }

    private enum TooManyFields implements CallPolicy.Field {
        F00, F01, F02, F03, F04, F05, F06, F07,
        F08, F09, F10, F11, F12, F13, F14, F15,
        F16, F17, F18, F19, F20, F21, F22, F23,
        F24, F25, F26, F27, F28, F29, F30, F31,
        F32, F33, F34, F35, F36, F37, F38, F39,
        F40, F41, F42, F43, F44, F45, F46, F47,
        F48, F49, F50, F51, F52, F53, F54, F55,
        F56, F57, F58, F59, F60, F61, F62, F63,
        F64

        String headerName() { 'X-' + name() }
        CallPolicy.Presence presence() { OPTIONAL }
    }
}
