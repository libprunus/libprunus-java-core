package org.libprunus.file

import java.nio.file.Path
import java.util.function.BooleanSupplier
import org.libprunus.file.fixture.CheckedPackage
import org.libprunus.file.fixture.FileInspectionLimitsBuilder
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import org.libprunus.file.fixture.RefusalLog
import org.libprunus.file.fixture.RefusedPackages
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageRequestSpec extends Specification {
    private static final byte[] DEEP_PROPERTIES_PACKAGE = RefusedPackages.bytes(RefusedPackages.Variant.XML_DEEPER_THAN_BOUND)
    private static final int ONE_LESS = 1
    private static final int SINGLE_RELATIONSHIP = 1
    private static final int DEEP_PACKAGE_RELATIONSHIPS = 2
    private static final String PRIVATE_REQUEST = 'private-request-sample.docx'

    enum Changed { DETECTOR, INPUT, LIMITS, XML_DEPTH, XML_NODES, CANCELLATION }

    @TempDir Path directory

    def "binds the detector private input budgets and cancellation to one package inspection"() {
        given:
        Path chosen = OfficePackageFixtures.write(directory, 'chosen.docx', DEEP_PROPERTIES_PACKAGE)
        Path other = OfficePackageFixtures.write(directory, 'other.docx', OfficePackageFixtures.zip(OfficePackageFixtures.wordParts()))
        def builder = new OfficePackageRequestBuilder().input(chosen)
        switch (changed) {
            case Changed.DETECTOR -> builder.detector(new OfficeFileDetector(OfficeFileDetector.Kind.SPREADSHEET))
            case Changed.INPUT -> builder.input(other)
            case Changed.LIMITS -> builder.limits(new FileInspectionLimitsBuilder().maximumMembers(2).build())
            case Changed.XML_DEPTH -> builder.maximumXmlDepth(2)
            case Changed.XML_NODES -> builder.maximumXmlNodes(3)
            case Changed.CANCELLATION -> builder.cancelled({ true } as BooleanSupplier)
        }

        when:
        def result = FileContentInspection.inspectOfficePackage(builder.build())

        then:
        verifyAll {
            OfficePackageRequestBuilder.verdict(result) == verdict
            !(result instanceof OfficePackageInspection.Checked) || result.relationships().size() == SINGLE_RELATIONSHIP
        }

        where:
        changed              || verdict
        Changed.DETECTOR     || 'FORMAT'
        Changed.INPUT        || 'CHECKED'
        Changed.LIMITS       || 'MEMBERS'
        Changed.XML_DEPTH    || 'XML_STRUCTURE'
        Changed.XML_NODES    || 'XML_STRUCTURE'
        Changed.CANCELLATION || 'CANCELLED'
    }

    def "an unchanged request over the same input is checked, so each changed budget above is the cause of its outcome"() {
        given:
        Path file = OfficePackageFixtures.write(directory, 'chosen.docx', DEEP_PROPERTIES_PACKAGE)

        when:
        def result = FileContentInspection.inspectOfficePackage(new OfficePackageRequestBuilder().input(file).build())

        then:
        verifyAll {
            result instanceof OfficePackageInspection.Checked
            result.relationships().size() == DEEP_PACKAGE_RELATIONSHIPS
        }
    }

    def "applies the optional expanded byte limit before handing excess input to XML or relationship readers"() {
        given:
        byte[] bytes = CheckedPackage.bytes()
        Path file = OfficePackageFixtures.write(directory, 'letter.docx', bytes)
        long measured = OfficePackageFixtures.memberBytes(bytes)
        Long limit = switch (bound) {
            case Bound.ABSENT -> null
            case Bound.ZERO -> 0L
            case Bound.EXACT -> measured
            case Bound.ONE_SHORT -> measured - ONE_LESS
        }

        when:
        def result = FileContentInspection.inspectOfficePackage(
                new OfficePackageRequestBuilder().input(file).maximumExpandedBytes(limit).build())

        then:
        verifyAll {
            OfficePackageRequestBuilder.verdict(result) == verdict
            !(result instanceof OfficePackageInspection.Checked) || result.expandedBytes() == measured
        }

        where:
        bound            || verdict
        Bound.ABSENT     || 'CHECKED'
        Bound.EXACT      || 'CHECKED'
        Bound.ZERO       || 'EXPANDED_BYTES'
        Bound.ONE_SHORT  || 'EXPANDED_BYTES'
    }

    def "refuses by expanded bytes before a document type declaration beyond the bound reaches an XML reader"() {
        given:
        byte[] bytes = RefusedPackages.bytes(RefusedPackages.Variant.DOCUMENT_TYPE_DECLARATION)
        Path file = OfficePackageFixtures.write(directory, 'declared.docx', bytes)

        when:
        def bounded = FileContentInspection.inspectOfficePackage(
                new OfficePackageRequestBuilder().input(file).maximumExpandedBytes(0L).build())
        def unbounded = FileContentInspection.inspectOfficePackage(new OfficePackageRequestBuilder().input(file).build())

        then:
        verifyAll {
            bounded == new OfficePackageInspection.Rejected(OfficePackageRefusal.EXPANDED_BYTES)
            unbounded == new OfficePackageInspection.Rejected(OfficePackageRefusal.XML_DTD_FORBIDDEN)
        }
    }

    def "refuses a negative limit when the request is built"() {
        given:
        Path file = OfficePackageFixtures.write(directory, 'letter.docx', CheckedPackage.bytes())
        def builder = new OfficePackageRequestBuilder().input(file)
        switch (limit) {
            case Limit.EXPANDED_BYTES -> builder.maximumExpandedBytes(-1L)
            case Limit.XML_DEPTH -> builder.maximumXmlDepth(-1)
            case Limit.XML_NODES -> builder.maximumXmlNodes(-1L)
        }

        when:
        builder.build()

        then:
        thrown(IllegalArgumentException)

        where:
        limit << Limit.values().toList()
    }

    def "accepts zero for every limit and then refuses what the limit forbids"() {
        given:
        Path file = OfficePackageFixtures.write(directory, 'letter.docx', CheckedPackage.bytes())
        def builder = new OfficePackageRequestBuilder().input(file)
        switch (limit) {
            case Limit.EXPANDED_BYTES -> builder.maximumExpandedBytes(0L)
            case Limit.XML_DEPTH -> builder.maximumXmlDepth(0)
            case Limit.XML_NODES -> builder.maximumXmlNodes(0L)
        }

        when:
        def result = FileContentInspection.inspectOfficePackage(builder.build())

        then:
        OfficePackageRequestBuilder.verdict(result) == verdict

        where:
        limit                  || verdict
        Limit.EXPANDED_BYTES   || 'EXPANDED_BYTES'
        Limit.XML_DEPTH        || 'XML_STRUCTURE'
        Limit.XML_NODES        || 'XML_STRUCTURE'
    }

    def "a request selects depth #expected from the file limits or an explicit override of #override"() {
        given:
        def limits = new FileInspectionLimitsBuilder().maximumOfficeXmlDepth(3).build()
        def builder = new OfficePackageRequestBuilder().input(directory.resolve(PRIVATE_REQUEST)).limits(limits)
        if (override != null) builder.maximumXmlDepth(override)

        when:
        def request = builder.build()

        then:
        request.maximumXmlDepth() == expected

        where:
        override || expected
        null     || 3
        0        || 0
        140      || 140
    }

    def "a negative Office request setting #setting logs one debug line without the input path or setting value"() {
        given:
        def builder = new OfficePackageRequestBuilder().input(directory.resolve(PRIVATE_REQUEST))
        builder."$setting"(value)
        def logs = RefusalLog.capture()

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Office package limits must be nonnegative'
            logs.refusals() == ["FINE Office inspection refused: rule=invalid-setting stage=request setting=${setting}".toString()]
            logs.omits(PRIVATE_REQUEST)
            logs.omits(value.toString())
        }

        cleanup:
        logs?.close()

        where:
        setting                | value
        'maximumExpandedBytes' | -97L
        'maximumXmlDepth'      | -97
        'maximumXmlNodes'      | -97L
    }

    def "refusing the first XML node logs the node rule and part kind without the input path"() {
        given:
        Path file = OfficePackageFixtures.write(directory, PRIVATE_REQUEST, CheckedPackage.bytes())
        def request = new OfficePackageRequestBuilder().input(file).maximumXmlNodes(0L).build()
        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspectOfficePackage(request)

        then:
        verifyAll {
            result == new OfficePackageInspection.Rejected(OfficePackageRefusal.XML_STRUCTURE)
            logs.refusals() == ['FINE Office inspection refused: rule=xml-nodes stage=content-types']
            logs.omits(PRIVATE_REQUEST)
        }

        cleanup:
        logs?.close()
    }

    def "a cancelled request returns cancellation and reports one debug line without the input path"() {
        given:
        Path file = OfficePackageFixtures.write(directory, PRIVATE_REQUEST, CheckedPackage.bytes())
        def request = new OfficePackageRequestBuilder().input(file).cancelled({ true } as BooleanSupplier).build()
        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspectOfficePackage(request)

        then:
        verifyAll {
            result instanceof OfficePackageInspection.Cancelled
            logs.refusals() == ['FINE Office inspection refused: rule=cancellation stage=request']
            logs.omits(PRIVATE_REQUEST)
        }

        cleanup:
        logs?.close()
    }

    def "a package refused for #rule logs one debug line naming the rule and stage without input data"() {
        given:
        Path file = OfficePackageFixtures.write(directory, PRIVATE_REQUEST, packageBytes(fixture))
        def builder = new OfficePackageRequestBuilder().input(file)
        if (refusal == OfficePackageRefusal.EXPANDED_BYTES) builder.maximumExpandedBytes(1L)
        if (refusal == OfficePackageRefusal.MEMBERS) {
            builder.limits(new FileInspectionLimitsBuilder().maximumMembers(2).build())
        }
        def request = builder.build()
        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspectOfficePackage(request)

        then:
        verifyAll {
            result == new OfficePackageInspection.Rejected(refusal)
            logs.refusals() == ["FINE Office inspection refused: rule=${rule} stage=${stage}".toString()]
            logs.omits(PRIVATE_REQUEST)
        }

        cleanup:
        logs?.close()

        where:
        rule                     | stage           | fixture                                       || refusal
        'format'                 | 'package'       | RefusedPackages.Variant.NOT_A_PACKAGE         || OfficePackageRefusal.FORMAT
        'encrypted'              | 'package'       | RefusedPackages.Variant.PASSWORD_PROTECTED     || OfficePackageRefusal.ENCRYPTED
        'expanded-bytes'         | 'package'       | RefusedPackages.Variant.EXPANDED_BEYOND_BOUND  || OfficePackageRefusal.EXPANDED_BYTES
        'members'                | 'package'       | RefusedPackages.Variant.MORE_MEMBERS_THAN_BOUND || OfficePackageRefusal.MEMBERS
        'complexity'             | 'package'       | RefusedPackages.Variant.CYCLIC_ALLOCATION_CHAIN || OfficePackageRefusal.TOO_COMPLEX
        'malformed-xml' | 'content-types' | null                                          || OfficePackageRefusal.XML_UNREADABLE
    }

    private static byte[] packageBytes(RefusedPackages.Variant fixture) {
        if (fixture != null) return RefusedPackages.bytes(fixture)
        def parts = OfficePackageFixtures.wordParts()
        parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(
                "<Types xmlns=\"${OfficeOpc.CONTENT_TYPES_NAMESPACE}\"><Default Extension=\"xml\" ContentType=\"${PRIVATE_REQUEST}\"/></Types>")
        OfficePackageFixtures.zip(parts)
    }

    enum Limit { EXPANDED_BYTES, XML_DEPTH, XML_NODES }

    enum Bound { ABSENT, ZERO, EXACT, ONE_SHORT }
}
