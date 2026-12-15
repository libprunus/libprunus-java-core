package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.CheckedPackage
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import org.libprunus.file.fixture.RefusalLog
import org.libprunus.file.fixture.RefusedPackages
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageRefusalSpec extends Specification {
    private static final int SINGLE_RELATIONSHIP = 1

    @TempDir Path directory

    def "the refusal set has the declared reasons in order"() {
        expect:
        OfficePackageRefusal.values()*.name() == [
            'FORMAT', 'ENCRYPTED', 'EXPANDED_BYTES', 'MEMBERS', 'XML_STRUCTURE', 'XML_UNREADABLE',
            'XML_DTD_FORBIDDEN', 'AMBIGUOUS_MEMBER', 'RELATIONSHIPS_UNREADABLE', 'INCONSISTENT_ENTRY', 'TOO_COMPLEX'
        ]
    }

    def "accepts the minimal valid package that every refusal variant derives from"() {
        given:
        Path file = OfficePackageFixtures.write(directory, 'minimal.docx', OfficePackageFixtures.zip(OfficePackageFixtures.wordParts()))

        when:
        def result = FileContentInspection.inspectOfficePackage(new OfficePackageRequestBuilder().input(file).build())

        then:
        verifyAll {
            result instanceof OfficePackageInspection.Checked
            result.relationships().size() == SINGLE_RELATIONSHIP
            result.relationships().first().origin() == new OfficePackageInspection.RelationshipOrigin.Root()
            result.relationships().first().target() == new OfficePackageInspection.RelationshipTarget.Internal(CheckedPackage.MAIN_PART)
        }
    }

    def "reports each Office package check refusal before handing a package to a reader"() {
        given:
        Path file = OfficePackageFixtures.write(directory, 'private-variant.docx', RefusedPackages.bytes(variant))
        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspectOfficePackage(RefusedPackages.request(variant, file))

        then:
        verifyAll {
            result == new OfficePackageInspection.Rejected(variant.refusal)
            !(result instanceof OfficePackageInspection.Checked)
            logs.refusals() == ["FINE Office inspection refused: rule=${rule} stage=${stage}".toString()]
            logs.omits('private-variant.docx')
        }

        cleanup:
        logs?.close()

        where:
        variant                                        || rule                 | stage
        RefusedPackages.Variant.NOT_A_PACKAGE           || 'format'             | 'package'
        RefusedPackages.Variant.PASSWORD_PROTECTED      || 'encrypted'          | 'package'
        RefusedPackages.Variant.EXPANDED_BEYOND_BOUND   || 'expanded-bytes'     | 'package'
        RefusedPackages.Variant.MORE_MEMBERS_THAN_BOUND || 'members'            | 'package'
        RefusedPackages.Variant.XML_DEEPER_THAN_BOUND   || 'xml-depth'          | 'part'
        RefusedPackages.Variant.MALFORMED_PROPERTIES_XML || 'malformed-xml'      | 'part'
        RefusedPackages.Variant.DOCUMENT_TYPE_DECLARATION || 'dtd'               | 'part'
        RefusedPackages.Variant.CASE_ALIASED_MEMBER     || 'ambiguous-member'   | 'package'
        RefusedPackages.Variant.UNREADABLE_RELATIONSHIP_PART || 'malformed-xml'  | 'relationships'
        RefusedPackages.Variant.MISSING_INTERNAL_TARGET || 'malformed-xml'      | 'relationships'
        RefusedPackages.Variant.DANGLING_RELATIONSHIP_ID || 'malformed-xml'      | 'relationships'
        RefusedPackages.Variant.LOCAL_HEADER_NAME_MISMATCH || 'inconsistent-entry' | 'package'
        RefusedPackages.Variant.CYCLIC_ALLOCATION_CHAIN || 'complexity'         | 'package'
    }

    def "every refusal reason is reached by at least one variant"() {
        expect:
        RefusedPackages.Variant.values()*.refusal.toSet() == OfficePackageRefusal.values().toList().toSet()
    }
}
