package org.libprunus.ai.usage

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withUsageLexemeLength
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.*
import static org.libprunus.ai.usage.UsageIssue.*

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.usage.UsageNormalizer.InputPartition
import org.libprunus.ai.usage.UsageNormalizer.WriteContainer
import spock.lang.Specification

class UsageNormalizationSpec extends Specification {

    def "the #profile usage lexeme budget accepts a count at exactly #cap UTF-16 units"() {
        given:
        def builder = boundedBuilder(configuredCap).number(OUTPUT, '17')
        def input = countAtLength(cap)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        def usage = builder.number(TOTAL_INPUT, input).build()

        then:
        usage.quantity(TOTAL_INPUT) == new Quantity.Reported(1, PROVIDER_FIELD)
        usage.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
        usage.checks().isEmpty()
        log.events.isEmpty()

        cleanup:
        log?.close()

        where:
        profile   | configuredCap || cap
        'default' | null          || 256
        'lowered' | 4             || 4
        'raised'  | 257           || 257
    }

    def "the #profile usage lexeme budget refuses #scenario at UTF-16 unit #length before reading it"() {
        given:
        def builder = boundedBuilder(configuredCap).number(OUTPUT, '17')
        def input = new CountProbe(countAtLength(length - suffix.length()) + suffix)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        def usage = builder.number(TOTAL_INPUT, input).build()

        then:
        verifyAll {
            usage.quantity(TOTAL_INPUT) == new Quantity.Unreported()
            usage.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
            usage.derivedQuantity(TOTAL_INPUT).isEmpty()
            usage.checks() == invalidCount()
            input.characterReads == 0
            input.subsequences == 0
            input.stringCopies == 0
            log.assertRefusal(RefusalRule.UTF16_LENGTH_LIMIT.label(), 'total input')
        }

        cleanup:
        log?.close()

        where:
        profile   | configuredCap | scenario                         | suffix || length
        'default' | null          | 'an otherwise valid count'       | ''     || 257
        'default' | null          | 'a count with a two-unit suffix' | '🧭'   || 257
        'lowered' | 4             | 'an otherwise valid count'       | ''     || 5
        'raised'  | 257           | 'an otherwise valid count'       | ''     || 258
    }

    def "a count within the lexeme budget still reports numeric overflow separately"() {
        given:
        def builder = observationBuilder().number(OUTPUT, '17')
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        def usage = builder.number(TOTAL_INPUT, '9223372036854775808').build()

        then:
        usage.quantity(TOTAL_INPUT) == new Quantity.Unreported()
        usage.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
        usage.checks() == invalidCount()
        log.assertRefusal(RefusalRule.OVERFLOW.label(), 'total input', '9223372036854775808')

        cleanup:
        log?.close()
    }

    def "normalizes each count observation with its own source and checks (#observation)"() {
        given:
        def builder = observationBuilder().number(OUTPUT, '17')
        observe(builder, observation)

        when:
        def result = builder.build()

        then:
        result.quantity(TOTAL_INPUT) == original
        result.derivedQuantity(TOTAL_INPUT).empty
        result.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
        result.checks() == checks

        where:
        observation                  || original                                     | checks
        null                         || new Quantity.Unreported()                    | []
        Observation.LITERAL_NULL             || new Quantity.Unreported()                    | []
        '12'                         || new Quantity.Reported(12, PROVIDER_FIELD)    | []
        '0'                          || new Quantity.Reported(0, PROVIDER_FIELD)     | []
        '-0.000e19'                  || new Quantity.Reported(0, PROVIDER_FIELD)     | []
        Observation.VERIFIED_ZERO    || new Quantity.Reported(0, VERIFIED_ZERO)       | []
        Observation.NOT_APPLICABLE   || new Quantity.NotApplicable()                 | []
        '12.5'                       || new Quantity.Unreported()                    | invalidCount()
        '-12'                        || new Quantity.Unreported()                    | invalidCount()
        ''                           || new Quantity.Unreported()                    | invalidCount()
        '01'                         || new Quantity.Unreported()                    | invalidCount()
        '+12'                        || new Quantity.Unreported()                    | invalidCount()
        ' 12'                        || new Quantity.Unreported()                    | invalidCount()
        '12e'                        || new Quantity.Unreported()                    | invalidCount()
        '12.'                        || new Quantity.Unreported()                    | invalidCount()
        '12e2x'                      || new Quantity.Unreported()                    | invalidCount()
    }

    def "a missing #subject logs the lowercase field without changing accepted counts"() {
        given:
        def builder = observationBuilder().number(OUTPUT, '17')
        def log = new RefusalLogCapture(UsageNormalizer.packageName)

        when:
        builder.number(dimension, lexeme)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            builder.@original == [(OUTPUT): new Quantity.Reported(17, PROVIDER_FIELD)]
            log.assertRefusal(RefusalRule.REQUIRED.label(), subject)
        }

        cleanup:
        log?.close()

        where:
        dimension   | lexeme || subject        | message
        null        | '1'    || 'dimension'    | 'Dimension is required'
        TOTAL_INPUT | null   || 'count lexeme' | 'Count lexeme is required'
    }

    def "retains the same exact count for integral decimal and exponent observations (#lexeme)"() {
        given:
        def builder = observationBuilder().number(TOTAL_INPUT, lexeme).number(OUTPUT, '17')

        when:
        def result = builder.build()

        then:
        result.quantity(TOTAL_INPUT) == original
        result.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
        result.checks() == checks

        where:
        lexeme     || original                                  | checks
        '120'      || new Quantity.Reported(120, PROVIDER_FIELD) | []
        '120.000'  || new Quantity.Reported(120, PROVIDER_FIELD) | []
        '1.20e+2'  || new Quantity.Reported(120, PROVIDER_FIELD) | []
        '1200E-1'  || new Quantity.Reported(120, PROVIDER_FIELD) | []
        '1201E-1'  || new Quantity.Unreported()                 | invalidCount()
    }

    def "retains independent output when a count reaches or exceeds the long boundary (#lexeme)"() {
        given:
        def builder = observationBuilder().number(TOTAL_INPUT, lexeme).number(OUTPUT, '17')

        when:
        def result = builder.build()

        then:
        result.quantity(TOTAL_INPUT) == original
        result.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
        result.checks() == checks

        where:
        lexeme                   || original                                              | checks
        '9223372036854775807'    || new Quantity.Reported(Long.MAX_VALUE, PROVIDER_FIELD) | []
        '9.223372036854775807e18' || new Quantity.Reported(Long.MAX_VALUE, PROVIDER_FIELD) | []
        '9223372036854775808'    || new Quantity.Unreported()                             | invalidCount()
        '92233720368547758070'   || new Quantity.Unreported()                             | invalidCount()
    }

    def "rejects an exponent outside the accepted bound before integer conversion (#lexeme)"() {
        given:
        def builder = observationBuilder().number(TOTAL_INPUT, lexeme).number(OUTPUT, '17')

        when:
        def result = builder.build()

        then:
        result.quantity(TOTAL_INPUT) == new Quantity.Unreported()
        result.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
        result.checks() == invalidCount()

        where:
        lexeme << ['1e600000000', '1e-999999999', '1e999999999999999999999']
    }

    def "normalizes each write container case while retaining exact write provenance (#scenario)"() {
        given:
        def builder = observationBuilder(InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE, container)
                .number(ORDINARY_INPUT, '10').notApplicable(CACHE_READ).number(OUTPUT, '17')
        counts.each { dimension, lexeme -> builder.number(dimension, lexeme) }
        if (container == WriteContainer.NOT_APPLICABLE) {
            ([CACHE_WRITE, CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR] - counts.keySet()).each {
                builder.notApplicable(it)
            }
        }

        when:
        def result = builder.build()

        then:
        result.writeTierShape() == shape
        result.quantity(CACHE_WRITE) == original
        result.quantity(CACHE_WRITE_FIVE_MINUTES) == expectedTiers[0]
        result.quantity(CACHE_WRITE_ONE_HOUR) == expectedTiers[1]
        result.derivedQuantity(CACHE_WRITE).orElse(null) == derived(derivedWrite)
        result.quantity(TOTAL_INPUT) == new Quantity.Unreported()
        result.derivedQuantity(TOTAL_INPUT).orElse(null) == derived(derivedInput)
        result.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
        result.checks() == checks

        where:
        scenario           | container                     | counts                                                          || shape                           | original                                    | derivedWrite | derivedInput | checks | expectedTiers
        'absent'           | WriteContainer.ABSENT         | [(CACHE_WRITE): '248']                                          || WriteTierShape.ABSENT           | new Quantity.Reported(248, PROVIDER_FIELD) | null         | 258L         | [] | [new Quantity.Unreported(), new Quantity.Unreported()]
        'absent with five-minute tier' | WriteContainer.ABSENT | [(CACHE_WRITE_FIVE_MINUTES): '148']                         || WriteTierShape.CONFLICT         | new Quantity.Unreported()                  | null         | null         | [writeConflict()] | [new Quantity.Reported(148, PROVIDER_FIELD), new Quantity.Unreported()]
        'absent with one-hour tier'    | WriteContainer.ABSENT | [(CACHE_WRITE_ONE_HOUR): '100']                             || WriteTierShape.CONFLICT         | new Quantity.Unreported()                  | null         | null         | [writeConflict()] | [new Quantity.Unreported(), new Quantity.Reported(100, PROVIDER_FIELD)]
        'empty'            | WriteContainer.OBJECT         | [:]                                                              || WriteTierShape.PARTIAL          | new Quantity.Unreported()                  | null         | null         | [] | [new Quantity.Unreported(), new Quantity.Unreported()]
        'five-minute only' | WriteContainer.OBJECT         | [(CACHE_WRITE_FIVE_MINUTES): '148']                              || WriteTierShape.PARTIAL          | new Quantity.Unreported()                  | null         | null         | [] | [new Quantity.Reported(148, PROVIDER_FIELD), new Quantity.Unreported()]
        'one-hour only'    | WriteContainer.OBJECT         | [(CACHE_WRITE_ONE_HOUR): '100']                                  || WriteTierShape.PARTIAL          | new Quantity.Unreported()                  | null         | null         | [] | [new Quantity.Unreported(), new Quantity.Reported(100, PROVIDER_FIELD)]
        'derived total'    | WriteContainer.OBJECT         | [(CACHE_WRITE_FIVE_MINUTES): '148', (CACHE_WRITE_ONE_HOUR): '100']|| WriteTierShape.COMPLETE         | new Quantity.Unreported()                  | 248L         | 258L         | [] | [new Quantity.Reported(148, PROVIDER_FIELD), new Quantity.Reported(100, PROVIDER_FIELD)]
        'matching total'   | WriteContainer.OBJECT         | tierCounts('248', '148', '100')                                  || WriteTierShape.COMPLETE         | new Quantity.Reported(248, PROVIDER_FIELD) | null         | 258L         | [] | [new Quantity.Reported(148, PROVIDER_FIELD), new Quantity.Reported(100, PROVIDER_FIELD)]
        'reported zero'    | WriteContainer.OBJECT         | tierCounts('0', '0', '0')                                        || WriteTierShape.COMPLETE         | new Quantity.Reported(0, PROVIDER_FIELD)   | null         | 10L          | [] | [new Quantity.Reported(0, PROVIDER_FIELD), new Quantity.Reported(0, PROVIDER_FIELD)]
        'conflicting total'| WriteContainer.OBJECT         | tierCounts('247', '148', '100')                                  || WriteTierShape.CONFLICT         | new Quantity.Reported(247, PROVIDER_FIELD) | null         | null         | [writeConflict()] | [new Quantity.Reported(148, PROVIDER_FIELD), new Quantity.Reported(100, PROVIDER_FIELD)]
        'null'             | WriteContainer.NULL           | [:]                                                              || WriteTierShape.INVALID_CONTAINER| new Quantity.Unreported()                  | null         | null         | [invalidWriteContainer()] | [new Quantity.Unreported(), new Quantity.Unreported()]
        'non-object'       | WriteContainer.NON_OBJECT     | [:]                                                              || WriteTierShape.INVALID_CONTAINER| new Quantity.Unreported()                  | null         | null         | [invalidWriteContainer()] | [new Quantity.Unreported(), new Quantity.Unreported()]
        'inapplicable'     | WriteContainer.NOT_APPLICABLE | [:]                                                              || WriteTierShape.NOT_APPLICABLE   | new Quantity.NotApplicable()                | null         | 10L          | [] | [new Quantity.NotApplicable(), new Quantity.NotApplicable()]
        'inapplicable with five-minute tier' | WriteContainer.NOT_APPLICABLE | [(CACHE_WRITE_FIVE_MINUTES): '148']         || WriteTierShape.CONFLICT         | new Quantity.NotApplicable()                | null         | null         | [writeConflict()] | [new Quantity.Reported(148, PROVIDER_FIELD), new Quantity.NotApplicable()]
        'overflowing tiers' | WriteContainer.OBJECT | [(CACHE_WRITE_FIVE_MINUTES): Long.MAX_VALUE.toString(), (CACHE_WRITE_ONE_HOUR): '1'] || WriteTierShape.COMPLETE | new Quantity.Unreported() | null | null | [new UsageCheck(DERIVED_COUNT_OUT_OF_RANGE, Set.of(CACHE_WRITE))] | [new Quantity.Reported(Long.MAX_VALUE, PROVIDER_FIELD), new Quantity.Reported(1, PROVIDER_FIELD)]
    }

    def "refuses a duplicate numeric observation before reading its lexeme"() {
        given:
        def builder = observationBuilder().number(TOTAL_INPUT, '19')
        CharSequence unreadable = new CharSequence() {
            int length() { throw new AssertionError('Duplicate observation measured its lexeme') }
            CharSequence subSequence(int start, int end) { throw new AssertionError('Duplicate observation sliced its lexeme') }
            @Override
            char charAt(int index) {
                throw new AssertionError('Duplicate observation traversed its lexeme')
            }
        }
        def log = new RefusalLogCapture()

        when:
        builder.number(TOTAL_INPUT, unreadable)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Duplicate observation dimension'
        log.assertRefusal(RefusalRule.DUPLICATE.label(), 'observation dimension')
        builder.build().quantity(TOTAL_INPUT) == new Quantity.Reported(19, PROVIDER_FIELD)

        cleanup:
        log?.close()
    }

    def "consumes the numeric lexeme when the observation is registered"() {
        given:
        def lexeme = new StringBuilder('120')
        def builder = observationBuilder().number(TOTAL_INPUT, lexeme).number(OUTPUT, '17')

        when:
        lexeme.replace(0, lexeme.length(), '999')
        def result = builder.build()

        then:
        result.quantity(TOTAL_INPUT) == new Quantity.Reported(120, PROVIDER_FIELD)
        result.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
        result.checks().empty
    }

    def "derives inclusive input from a declared ordinary partition and reported cache writes"() {
        given:
        def builder = observationBuilder(InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE)
                .number(ORDINARY_INPUT, '10').notApplicable(CACHE_READ).number(CACHE_WRITE, '5')

        when:
        def result = builder.build()

        then:
        result.quantity(TOTAL_INPUT) == new Quantity.Unreported()
        result.derivedQuantity(TOTAL_INPUT) == Optional.of(new Quantity.Reported(15, DERIVED))
        result.checks().isEmpty()
    }

    def "rejects a null input partition without replacing the accepted partition"() {
        given:
        def builder = observationBuilder(InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE)
                .number(ORDINARY_INPUT, '10').notApplicable(CACHE_READ).number(CACHE_WRITE, '5')

        when:
        builder.inputPartition(null)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Input partition is required'

        builder.@partition == InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE
    }

    def "requires the partition and container to be supplied explicitly (#missing)"() {
        given:
        def builder = UsageNormalizer.builder().number(OUTPUT, '17')
        if (missing == MissingFact.PARTITION) {
            builder.writeContainer(WriteContainer.ABSENT)
        } else {
            builder.inputPartition(InputPartition.UNVERIFIED)
        }

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == message

        where:
        missing               || message
        MissingFact.PARTITION || 'Input partition is required'
        MissingFact.CONTAINER || 'Write container is required'
    }

    def "refuses a second observation for the same dimension"() {
        given:
        def builder = observationBuilder().number(OUTPUT, '17')

        when:
        builder.nullCount(OUTPUT).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Duplicate observation dimension'
    }

    def "refuses a duplicate numeric observation and keeps the first count"() {
        given:
        def builder = observationBuilder().number(OUTPUT, '17')

        when:
        builder.number(OUTPUT, '21')

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Duplicate observation dimension'

        builder.@original == [(OUTPUT): new Quantity.Reported(17, PROVIDER_FIELD)]
    }

    def "building usage normalization retains the observed output count"() {
        given:
        def builder = observationBuilder().number(OUTPUT, '17')

        when:
        def usage = builder.build()

        then:
        usage.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
    }

    def "a spent normalizer builder refuses to publish a second result"() {
        given:
        def builder = spentBuilder(observationBuilder().number(OUTPUT, '17'))

        when:
        builder.build()

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
    }

    private static UsageNormalizer.Builder boundedBuilder(Integer cap) {
        if (cap == null) {
            return observationBuilder()
        }
        UsageNormalizer.builder(withUsageLexemeLength(cap))
                .inputPartition(InputPartition.UNVERIFIED).writeContainer(WriteContainer.ABSENT)
    }

    private static String countAtLength(int length) {
        '1e' + '0'.repeat(length - 2)
    }

    private static final class CountProbe implements CharSequence {
        private final String input
        int characterReads
        int subsequences
        int stringCopies

        CountProbe(String input) {
            this.input = input
        }

        @Override
        int length() {
            input.length()
        }

        @Override
        char charAt(int index) {
            characterReads++
            input.charAt(index)
        }

        @Override
        CharSequence subSequence(int start, int end) {
            subsequences++
            input.subSequence(start, end)
        }

        @Override
        String toString() {
            stringCopies++
            input
        }
    }

    private static UsageNormalizer.Builder observationBuilder(
            InputPartition partition = InputPartition.UNVERIFIED, WriteContainer container = WriteContainer.ABSENT) {
        UsageNormalizer.builder().inputPartition(partition).writeContainer(container)
    }

    private static void observe(UsageNormalizer.Builder builder, Object observation) {
        switch (observation) {
            case null -> {}
            case Observation.LITERAL_NULL -> builder.nullCount(TOTAL_INPUT)
            case Observation.VERIFIED_ZERO -> builder.verifiedZero(TOTAL_INPUT)
            case Observation.NOT_APPLICABLE -> builder.notApplicable(TOTAL_INPUT)
            default -> builder.number(TOTAL_INPUT, (String) observation)
        }
    }

    private static List<UsageCheck> invalidCount() {
        [new UsageCheck(COUNT_INVALID, Set.of(TOTAL_INPUT))]
    }

    private static Map<Dimension, String> tierCounts(String total, String fiveMinutes, String oneHour) {
        [(CACHE_WRITE): total, (CACHE_WRITE_FIVE_MINUTES): fiveMinutes, (CACHE_WRITE_ONE_HOUR): oneHour]
    }

    private static UsageCheck writeConflict() {
        new UsageCheck(USAGE_PARTITION_CONFLICT, Set.of(CACHE_WRITE, CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR))
    }

    private static UsageCheck invalidWriteContainer() {
        new UsageCheck(WRITE_CONTAINER_INVALID, Set.of(CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR))
    }

    private static Quantity.Reported derived(Long value) {
        value == null ? null : new Quantity.Reported(value, DERIVED)
    }

    private enum MissingFact {
        PARTITION, CONTAINER
    }

    private enum Observation {
        LITERAL_NULL, VERIFIED_ZERO, NOT_APPLICABLE
    }
}
