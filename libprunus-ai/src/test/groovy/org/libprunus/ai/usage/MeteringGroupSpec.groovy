package org.libprunus.ai.usage

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.*
import static org.libprunus.ai.usage.fixture.MeteringFacts.*

import spock.lang.Specification

class MeteringGroupSpec extends Specification {

    def "retains coherent original coverage, exact source totals, and explicit inapplicability"() {
        given:
        def reported = coverage(2)
        def unreported = coverage(0, 2)
        def write = total(CACHE_WRITE, 496, unreported, DERIVED)
        def providerZero = total(CACHE_READ, 0, reported)
        def verifiedZero = total(REASONING, 0, reported, VERIFIED_ZERO)
        def totals = [write, providerZero, verifiedZero,
                      total(CACHE_WRITE_FIVE_MINUTES, 296, reported),
                      total(CACHE_WRITE_ONE_HOUR, 200, reported)]
        def inapplicable = EnumSet.of(SEARCH)

        when:
        def result = group(2, totals, WriteTierShape.COMPLETE).notApplicable(inapplicable).build()
        totals.clear()
        inapplicable.clear()

        then:
        result.observations().value() == 2G
        result.totals().size() == 5
        result.totals().find { it.dimension() == CACHE_WRITE }.coverage() == unreported
        result.totals().find { it.dimension() == CACHE_WRITE }.exactSum() == 496G
        result.totals().find { it.dimension() == CACHE_READ }.exactSum() == 0G
        result.totals().find { it.dimension() == REASONING }.source() == VERIFIED_ZERO
        result.notApplicable() == Set.of(SEARCH)
        !result.totals()*.dimension().contains(OUTPUT)
        !result.notApplicable().contains(OUTPUT)
        result.checks().empty
    }

    def "refuses contradictory coverage or sources before publishing a group (#defect)"() {
        given:
        def reported = coverage(2)
        def missing = coverage(0, 2)
        def original = total(OUTPUT, 11, reported)
        def totals = switch (defect) {
            case Defect.INCOMPLETE_COVERAGE -> [total(OUTPUT, 11, coverage(1))]
            case Defect.MIXED_ORIGINAL_COVERAGE -> [total(OUTPUT, 11, coverage(1, 1))]
            case Defect.DISAGREEING_VIEWS -> [original, total(OUTPUT, 12, missing, DERIVED)]
            case Defect.DUPLICATE_SOURCE -> [original, original]
            case Defect.MULTIPLE_ORIGINAL_SOURCES -> [original, total(OUTPUT, 0, reported, VERIFIED_ZERO)]
            case Defect.INAPPLICABLE_TOTAL -> [original]
            case Defect.INAPPLICABLE_COVERAGE -> [total(OUTPUT, 11, coverage(0, 0, 2), DERIVED)]
            case Defect.DUPLICATE_DERIVED_SOURCE -> [total(OUTPUT, 11, missing, DERIVED), total(OUTPUT, 12, missing, DERIVED)]
            case Defect.MISSING_ORIGINAL_SOURCE -> [total(OUTPUT, 11, reported, DERIVED)]
            case Defect.UNREPORTED_ORIGINAL -> [total(OUTPUT, 11, missing)]
            case Defect.REPORTED_WITH_UNREPORTED -> [total(OUTPUT, 11, coverage(2, 1))]
            case Defect.UNREPORTED_WITH_REPORTED -> [total(OUTPUT, 11, coverage(1, 2), DERIVED)]
        }
        def builder = group(2, totals)
        if (defect == Defect.INAPPLICABLE_TOTAL) {
            builder.notApplicable(Set.of(OUTPUT))
        }

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        defect                          || message
        Defect.INCOMPLETE_COVERAGE       || 'Incompatible original group coverage'
        Defect.MIXED_ORIGINAL_COVERAGE   || 'Incompatible original group coverage'
        Defect.DISAGREEING_VIEWS         || 'Inconsistent coverage across quantity sources'
        Defect.DUPLICATE_SOURCE          || 'Incompatible original group source'
        Defect.MULTIPLE_ORIGINAL_SOURCES || 'Incompatible original group source'
        Defect.INAPPLICABLE_TOTAL        || 'Incompatible original group coverage'
        Defect.INAPPLICABLE_COVERAGE     || 'Incompatible original group coverage'
        Defect.DUPLICATE_DERIVED_SOURCE  || 'Duplicate derived group total'
        Defect.MISSING_ORIGINAL_SOURCE  || 'Reported original coverage requires an original total'
        Defect.UNREPORTED_ORIGINAL      || 'Incompatible original group source'
        Defect.REPORTED_WITH_UNREPORTED || 'Incompatible original group coverage'
        Defect.UNREPORTED_WITH_REPORTED || 'Incompatible original group coverage'
    }

    def "refuses an empty metering group without publishing totals"() {
        given:
        def builder = group(0, [])

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Metering group must be nonempty'
    }

    def "checks a complete group's write tiers against its #source total"() {
        given:
        def tiers = [total(CACHE_WRITE_FIVE_MINUTES, 7, coverage(2)), total(CACHE_WRITE_ONE_HOUR, 3, coverage(2))]
        def builder = group(2, tiers + total(CACHE_WRITE, 9, originalCoverage, source), WriteTierShape.COMPLETE)

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Complete write tiers must agree with the total'

        where:
        source         || originalCoverage
        PROVIDER_FIELD || coverage(2)
        DERIVED        || coverage(0, 2)
    }

    def 'a partial write group retains the available tier and leaves an unreported total absent'() {
        given:
        def tier = total(dimension, 7, coverage(2))
        def reportedTotal = total(CACHE_WRITE, 9, coverage(2))
        def supplied = hasTotal ? [tier, reportedTotal] : [tier]

        when:
        def result = group(2, supplied, WriteTierShape.PARTIAL).build()

        then:
        verifyAll {
            result.totals() == supplied
            result.writeTierShape() == WriteTierShape.PARTIAL
            result.notApplicable().isEmpty()
            result.checks().isEmpty()
        }

        where:
        [dimension, hasTotal] << [[CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR], [true, false]].combinations()
    }

    def 'a #shape write group refuses an inapplicable billable total when one or more tiers were reported'() {
        given:
        def tiers = [total(CACHE_WRITE_FIVE_MINUTES, 7, coverage(2))]
        if (shape == WriteTierShape.COMPLETE) tiers.add(total(CACHE_WRITE_ONE_HOUR, 3, coverage(2)))
        def builder = group(2, tiers, shape).notApplicable(Set.of(CACHE_WRITE))
        MeteringGroup result

        when:
        result = builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == diagnostic
            result == null
        }

        where:
        shape                   || diagnostic
        WriteTierShape.PARTIAL  || 'A reported write tier must fit the applicable total'
        WriteTierShape.COMPLETE || 'Complete write tiers must agree with the total'
    }

    def 'a partial group rejects a #source total smaller than the observed tier'() {
        given:
        def tier = total(CACHE_WRITE_ONE_HOUR, 7, coverage(2))
        def metered = total(CACHE_WRITE, 6, source == DERIVED ? coverage(0, 2) : coverage(2), source)
        def builder = group(2, [tier, metered], WriteTierShape.PARTIAL)
        MeteringGroup result

        when:
        result = builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'A reported write tier must fit the applicable total'
            result == null
        }

        where:
        source << [PROVIDER_FIELD, DERIVED]
    }

    def "accepts the exact limit of one original and one derived total per dimension"() {
        given:
        def supplied = Dimension.values().collectMany { dimension ->
            int amount = dimension == CACHE_WRITE ? 2 : 1
            [total(dimension, amount, coverage(1)), total(dimension, amount, coverage(1), DERIVED)]
        }

        when:
        def metering = group(1, supplied, WriteTierShape.COMPLETE).build()

        then:
        metering.totals().size() == 22
        metering.totals() == supplied
    }

    def "rejects an oversized totals list without replacing the accepted totals"() {
        given:
        def original = total(OUTPUT, 11, coverage(2))
        def builder = group(2, [original])
        def tooMany = Collections.nCopies(2 * Dimension.values().length + 1, original)

        when:
        builder.totals(tooMany)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Too many metered totals'

        builder.build().totals() == [original]
    }

    def "building a metering group retains the supplied total"() {
        given:
        def output = total(OUTPUT, 11, coverage(2))
        def builder = group(2, [output])

        when:
        def original = builder.build()

        then:
        original.totals() == [output]
    }

    def "refuses to publish a metering group twice from one builder"() {
        given:
        def output = total(OUTPUT, 11, coverage(2))
        def builder = spentBuilder(group(2, [output]))

        when:
        builder.build()

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
    }

    private enum Defect {
        INCOMPLETE_COVERAGE, MIXED_ORIGINAL_COVERAGE, DISAGREEING_VIEWS,
        DUPLICATE_SOURCE, MULTIPLE_ORIGINAL_SOURCES, INAPPLICABLE_TOTAL,
        INAPPLICABLE_COVERAGE, DUPLICATE_DERIVED_SOURCE, MISSING_ORIGINAL_SOURCE, UNREPORTED_ORIGINAL,
        REPORTED_WITH_UNREPORTED, UNREPORTED_WITH_REPORTED
    }
}
