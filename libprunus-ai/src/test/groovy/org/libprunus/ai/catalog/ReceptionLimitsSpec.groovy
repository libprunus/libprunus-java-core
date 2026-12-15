package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.receptionBuilder
import static org.libprunus.ai.clock.fixture.DurationBoundaries.FIRST_OVERFLOWING_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.MAXIMUM_NANOSECOND_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.NEGATIVE_NANOSECOND
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder

import java.time.Duration
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ReceptionLimitsSpec extends Specification {
    def "reception gives #field its #configuration value"() {
        given:
        def builder = ReceptionLimits.builder()
        if (value != null) {
            field.set(builder, value)
        }

        when:
        def limits = builder.build()

        then:
        field.read(limits) == expected
        field.read(ReceptionLimits.builder().build()) == defaultValue

        where:
        field | configuration | value || expected | defaultValue
        Field.WIRE_BYTES        | Configuration.DEFAULT | null                   || 201_392_128L           | 201_392_128L
        Field.WIRE_BYTES        | Configuration.LOWERED | 1L                     || 1L                     | 201_392_128L
        Field.WIRE_BYTES        | Configuration.RAISED  | 201_392_129L           || 201_392_129L           | 201_392_128L
        Field.DECODED_BYTES     | Configuration.DEFAULT | null                   || 201_392_128L           | 201_392_128L
        Field.DECODED_BYTES     | Configuration.LOWERED | 1L                     || 1L                     | 201_392_128L
        Field.DECODED_BYTES     | Configuration.RAISED  | 201_392_129L           || 201_392_129L           | 201_392_128L
        Field.RECORDS          | Configuration.DEFAULT | null                   || 1_024                  | 1_024
        Field.RECORDS          | Configuration.LOWERED | 1                      || 1                      | 1_024
        Field.RECORDS          | Configuration.RAISED  | 1_025                  || 1_025                  | 1_024
        Field.RECORD_BYTES      | Configuration.DEFAULT | null                   || 8_388_608              | 8_388_608
        Field.RECORD_BYTES      | Configuration.LOWERED | 1                      || 1                      | 8_388_608
        Field.RECORD_BYTES      | Configuration.RAISED  | 8_388_609              || 8_388_609              | 8_388_608
        Field.JSON_DEPTH        | Configuration.DEFAULT | null                   || 1_000                  | 1_000
        Field.JSON_DEPTH        | Configuration.LOWERED | 0                      || 0                      | 1_000
        Field.JSON_DEPTH        | Configuration.RAISED  | 1_001                  || 1_001                  | 1_000
        Field.OBSERVATION_BYTES | Configuration.DEFAULT | null                   || 16_384                 | 16_384
        Field.OBSERVATION_BYTES | Configuration.LOWERED | 0                      || 0                      | 16_384
        Field.OBSERVATION_BYTES | Configuration.RAISED  | 16_385                 || 16_385                 | 16_384
        Field.BODY_IDLE         | Configuration.DEFAULT | null                   || Duration.ofSeconds(10) | Duration.ofSeconds(10)
        Field.BODY_IDLE         | Configuration.LOWERED | Duration.ofNanos(1)    || Duration.ofNanos(1)    | Duration.ofSeconds(10)
        Field.BODY_IDLE         | Configuration.RAISED  | Duration.ofSeconds(11) || Duration.ofSeconds(11) | Duration.ofSeconds(10)
    }

    def "configuring #subject leaves the other reception allowance at its own default"() {
        given:
        def builder = ReceptionLimits.builder()
        subject.set(builder, adjusted)

        when:
        def limits = builder.build()

        then:
        limits.records() == expectedRecords
        limits.observationBytes() == expectedObservationBytes

        where:
        subject                 | adjusted || expectedRecords | expectedObservationBytes
        Field.RECORDS           | 7        || 7               | 16_384
        Field.OBSERVATION_BYTES | 11       || 1_024           | 11
    }

    def "receive header count and representation use their own adjustable effective bounds"() {
        when:
        def defaults = ReceptionLimits.builder().build()
        def adjusted = ReceptionLimits.builder().headerCount(count).headerBytes(bytes).build()

        then:
        verifyAll {
            defaults.headerCount() == 100
            defaults.headerBytes() == 32_768
            adjusted.headerCount() == count
            adjusted.headerBytes() == bytes
            adjusted != defaults
        }

        where:
        count             | bytes
        1                 | 1
        Integer.MAX_VALUE | Integer.MAX_VALUE
    }

    def "accepts the declared extreme values"() {
        given:
        def supplied = [
            wireBytes: wire, decodedBytes: decoded, records: records, recordBytes: recordBytes,
            jsonDepth: depth, observationBytes: observation, bodyIdle: idle
        ]

        when:
        def limits = receptionBuilder(supplied).build()

        then:
        verifyAll {
            limits.wireBytes() == wire
            limits.decodedBytes() == decoded
            limits.records() == records
            limits.recordBytes() == recordBytes
            limits.jsonDepth() == depth
            limits.observationBytes() == observation
            limits.bodyIdle() == idle
        }

        where:
        wire           | decoded           | records           | recordBytes        | depth             | observation           | idle
        1L             | 2L                | 1                 | 1                  | 0                 | 0                     | Duration.ofNanos(1)
        Long.MAX_VALUE | Long.MAX_VALUE    | Integer.MAX_VALUE | Bytes.MAXIMUM_SIZE | Integer.MAX_VALUE | Integer.MAX_VALUE     | MAXIMUM_NANOSECOND_DURATION
    }

    def "rejects #invalid"() {
        given:
        def builder = receptionBuilder(changes)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == message
        log.assertRefusal(rule, subject)

        cleanup:
        log?.close()

        where:
        invalid                    | changes                                   || message | rule | subject
        'zero wire bytes'          | [wireBytes: 0L]                           || 'Reception size or shape limit is out of range' | RefusalRule.RANGE.label() | 'wire bytes'
        'zero decoded bytes'       | [decodedBytes: 0L]                        || 'Reception size or shape limit is out of range' | RefusalRule.RANGE.label() | 'decoded bytes'
        'zero header count'        | [headerCount: 0]                          || 'Reception size or shape limit is out of range' | RefusalRule.RANGE.label() | 'header count'
        'zero header bytes'        | [headerBytes: 0]                          || 'Reception size or shape limit is out of range' | RefusalRule.RANGE.label() | 'header bytes'
        'zero records'             | [records: 0]                              || 'Reception size or shape limit is out of range' | RefusalRule.RANGE.label() | 'record count'
        'zero record bytes'        | [recordBytes: 0]                          || 'Reception size or shape limit is out of range' | RefusalRule.RANGE.label() | 'record bytes'
        'one byte over record cap' | [recordBytes: Bytes.MAXIMUM_SIZE + 1]      || 'Reception size or shape limit is out of range' | RefusalRule.RANGE.label() | 'record bytes'
        'negative JSON depth'      | [jsonDepth: -1]                           || 'Reception size or shape limit is out of range' | RefusalRule.RANGE.label() | 'json depth'
        'negative observation cap' | [observationBytes: -1]                   || 'Reception size or shape limit is out of range' | RefusalRule.RANGE.label() | 'observation bytes'
        'zero idle duration'       | [bodyIdle: Duration.ZERO]                 || 'Body idle duration must be positive' | RefusalRule.POSITIVE.label() | 'body idle'
        'negative idle duration'   | [bodyIdle: NEGATIVE_NANOSECOND]           || 'Body idle duration must be positive' | RefusalRule.POSITIVE.label() | 'body idle'
        'idle duration overflow'   | [bodyIdle: FIRST_OVERFLOWING_DURATION]     || 'Body idle duration exceeds the nanosecond range' | RefusalRule.NANOSECOND_RANGE.label() | 'body idle'
    }

    def "a null body idle duration is refused at the setter"() {
        given:
        def builder = ReceptionLimits.builder()
        def log = new RefusalLogCapture()

        when:
        builder.bodyIdle(null)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Body idle is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'body idle')

        cleanup:
        log?.close()
    }

    def "building reception limits retains the configured JSON depth"() {
        given:
        def builder = receptionBuilder(jsonDepth: 7)

        when:
        def first = builder.build()

        then:
        first.jsonDepth() == 7
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(receptionBuilder(jsonDepth: 7))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    def "reception limits equality compares #scenario by value"() {
        given:
        def original = receptionBuilder().build()
        def compared = changes?.with { row -> receptionBuilder(row).build() }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario | changes || equal
        'independent equivalent' | [:] || true
        'wire bytes' | [wireBytes: 131_073L] || false
        'decoded bytes' | [decodedBytes: 262_145L] || false
        'records' | [records: 33] || false
        'record bytes' | [recordBytes: 4_097] || false
        'JSON depth' | [jsonDepth: 9] || false
        'observation bytes' | [observationBytes: 129] || false
        'body idle' | [bodyIdle: Duration.ofSeconds(3)] || false
        'null' | null || false
    }
    private enum Configuration {
        DEFAULT, LOWERED, RAISED
    }
    private enum Field {
        WIRE_BYTES, DECODED_BYTES, RECORDS, RECORD_BYTES, JSON_DEPTH, OBSERVATION_BYTES, BODY_IDLE

        void set(ReceptionLimits.Builder builder, Object value) {
            switch (this) {
                case WIRE_BYTES:
                    builder.wireBytes(value)
                    return
                case DECODED_BYTES:
                    builder.decodedBytes(value)
                    return
                case RECORDS:
                    builder.records(value)
                    return
                case RECORD_BYTES:
                    builder.recordBytes(value)
                    return
                case JSON_DEPTH:
                    builder.jsonDepth(value)
                    return
                case OBSERVATION_BYTES:
                    builder.observationBytes(value)
                    return
                case BODY_IDLE:
                    builder.bodyIdle(value)
                    return
            }
            throw new AssertionError(this)
        }

        Object read(ReceptionLimits limits) {
            switch (this) {
                case WIRE_BYTES: return limits.wireBytes()
                case DECODED_BYTES: return limits.decodedBytes()
                case RECORDS: return limits.records()
                case RECORD_BYTES: return limits.recordBytes()
                case JSON_DEPTH: return limits.jsonDepth()
                case OBSERVATION_BYTES: return limits.observationBytes()
                case BODY_IDLE: return limits.bodyIdle()
            }
            throw new AssertionError(this)
        }
    }
}
