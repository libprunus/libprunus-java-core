package org.libprunus.file

import java.nio.file.Path
import java.util.OptionalLong
import java.util.function.BooleanSupplier
import org.libprunus.file.fixture.FileInspectionLimitsBuilder
import spock.lang.Specification

class OfficePackageRequestInternalsSpec extends Specification {
    private static final Path INPUT = Path.of('letter.docx')
    private static final long EXPANDED_LIMIT = 7_000

    private OfficePackageRequest.Builder minimal() {
        OfficePackageRequest.builder().detector(new OfficeFileDetector(OfficeFileDetector.Kind.WORD)).input(INPUT)
                .limits(new FileInspectionLimitsBuilder().maximumExpandedBytes(EXPANDED_LIMIT).build())
    }

    def "defaults the expanded bound to the inspection limits, leaves the XML node bound absent and takes the depth from the shared default"() {
        when:
        def request = minimal().build()

        then:
        verifyAll {
            request.maximumExpandedBytes() == EXPANDED_LIMIT
            request.maximumXmlNodes() == OptionalLong.empty()
            request.maximumXmlDepth() == FileInspectionLimits.DEFAULT_OFFICE_XML_DEPTH
            request.kind() == OfficeFileDetector.Kind.WORD
            request.input() == INPUT
            request.limits().maximumExpandedBytes() == EXPANDED_LIMIT
        }
    }

    def "an explicit expanded bound overrides the limits without giving the node bound a value while explicit node and depth bounds stay independent"() {
        when:
        def request = minimal().maximumExpandedBytes(11).maximumXmlDepth(5).maximumXmlNodes(13).build()
        def derived = minimal().maximumExpandedBytes(11).build()

        then:
        verifyAll {
            request.maximumExpandedBytes() == 11
            request.maximumXmlDepth() == 5
            request.maximumXmlNodes() == OptionalLong.of(13)
            derived.maximumXmlNodes() == OptionalLong.empty()
            derived.maximumExpandedBytes() == 11
        }
    }

    def "accepts zero for every bound"() {
        when:
        def zero = minimal().maximumExpandedBytes(0).maximumXmlDepth(0).maximumXmlNodes(0).build()

        then:
        verifyAll {
            zero.maximumExpandedBytes() == 0
            zero.maximumXmlDepth() == 0
            zero.maximumXmlNodes() == OptionalLong.of(0)
        }
    }

    def "refuses a negative bound"() {
        given:
        def builder = minimal()
        switch (limit) {
            case Limit.EXPANDED_BYTES -> builder.maximumExpandedBytes(-1)
            case Limit.XML_DEPTH -> builder.maximumXmlDepth(-1)
            case Limit.XML_NODES -> builder.maximumXmlNodes(-1)
        }

        when:
        builder.build()

        then:
        thrown(IllegalArgumentException)

        where:
        limit << Limit.values().toList()
    }

    def "refuses a request missing its detector, input or limits"() {
        given:
        def builder = OfficePackageRequest.builder()
        if (absent != RequestField.DETECTOR) builder.detector(new OfficeFileDetector(OfficeFileDetector.Kind.WORD))
        if (absent != RequestField.INPUT) builder.input(INPUT)
        if (absent != RequestField.LIMITS) builder.limits(new FileInspectionLimitsBuilder().build())

        when:
        builder.build()

        then:
        thrown(NullPointerException)

        where:
        absent << [RequestField.DETECTOR, RequestField.INPUT, RequestField.LIMITS]
    }

    def "refuses a null in any setter"() {
        given:
        def builder = OfficePackageRequest.builder()

        when:
        switch (setter) {
            case RequestField.DETECTOR -> builder.detector(null)
            case RequestField.INPUT -> builder.input(null)
            case RequestField.LIMITS -> builder.limits(null)
            case RequestField.CANCELLATION -> builder.cancelled(null)
        }

        then:
        thrown(NullPointerException)

        where:
        setter << RequestField.values().toList()
    }

    def "checkCancelled returns quietly while the supplier is false"() {
        given:
        def request = minimal().cancelled({ false } as BooleanSupplier).build()

        when:
        request.checkCancelled()

        then:
        noExceptionThrown()
    }

    def "checkCancelled stops with a cancelled result once the supplier is true"() {
        given:
        def request = minimal().cancelled({ true } as BooleanSupplier).build()

        when:
        request.checkCancelled()

        then:
        OfficePackageAbort stopped = thrown()
        stopped.result() == new OfficePackageInspection.Cancelled()
    }

    def "a request built without a supplier is never cancelled"() {
        when:
        minimal().build().checkCancelled()

        then:
        noExceptionThrown()
    }

    enum Limit { EXPANDED_BYTES, XML_DEPTH, XML_NODES }

    enum RequestField { DETECTOR, INPUT, LIMITS, CANCELLATION }
}
