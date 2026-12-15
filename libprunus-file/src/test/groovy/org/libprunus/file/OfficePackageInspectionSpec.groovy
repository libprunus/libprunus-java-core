package org.libprunus.file

import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.BooleanSupplier
import org.libprunus.file.fixture.CheckedPackage
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import org.libprunus.file.fixture.RefusedPackages
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageInspectionSpec extends Specification {
    private static final int CANCEL_AFTER_POLLS = 3
    private static final int ROOT_RELATIONSHIP_COUNT = CheckedPackage.rootRelationships().size()
    private static final int MAIN_RELATIONSHIP_COUNT = CheckedPackage.mainRelationships().size()
    private static final int INTERNAL_TARGET_COUNT = 2
    private static final int EXTERNAL_TARGET_COUNT = 2

    @TempDir Path directory

    def "returns a complete ordered relationship inventory or a closed rejection or cancellation"() {
        given:
        byte[] bytes = CheckedPackage.bytes()
        Path file = OfficePackageFixtures.write(directory, 'letter.docx', bytes)

        when:
        def result = FileContentInspection.inspectOfficePackage(new OfficePackageRequestBuilder().input(file).build())

        then:
        verifyAll {
            result instanceof OfficePackageInspection.Checked
            result.relationships().take(ROOT_RELATIONSHIP_COUNT) == CheckedPackage.rootRelationships()
            result.relationships().drop(ROOT_RELATIONSHIP_COUNT) == CheckedPackage.mainRelationships()
            result.expandedBytes() == OfficePackageFixtures.memberBytes(bytes)
        }
    }

    def "distinguishes internal and external targets and the root and part origins of every relationship"() {
        given:
        Path file = OfficePackageFixtures.write(directory, 'letter.docx', CheckedPackage.bytes())

        when:
        def relationships = FileContentInspection.inspectOfficePackage(
                new OfficePackageRequestBuilder().input(file).build()).relationships()

        then:
        verifyAll {
            relationships.findAll { it.target() instanceof OfficePackageInspection.RelationshipTarget.Internal }.size() == INTERNAL_TARGET_COUNT
            relationships.findAll { it.target() instanceof OfficePackageInspection.RelationshipTarget.External }.size() == EXTERNAL_TARGET_COUNT
            relationships.findAll { it.origin() instanceof OfficePackageInspection.RelationshipOrigin.Root }.size() == ROOT_RELATIONSHIP_COUNT
            relationships.findAll { it.origin() == new OfficePackageInspection.RelationshipOrigin.Part(CheckedPackage.MAIN_PART) }.size() == MAIN_RELATIONSHIP_COUNT
        }
    }

    def "a rejected package carries only its closed reason and no relationship inventory or expanded byte measure"() {
        given:
        Path file = OfficePackageFixtures.write(directory, 'refused.docx',
                RefusedPackages.bytes(RefusedPackages.Variant.DANGLING_RELATIONSHIP_ID))

        when:
        def result = FileContentInspection.inspectOfficePackage(new OfficePackageRequestBuilder().input(file).build())

        then:
        verifyAll {
            result == new OfficePackageInspection.Rejected(OfficePackageRefusal.RELATIONSHIPS_UNREADABLE)
            !(result instanceof OfficePackageInspection.Checked)
        }
    }

    def "cancellation observed before the first poll or part way through the inspection yields only the cancelled result"() {
        given:
        Path file = OfficePackageFixtures.write(directory, 'letter.docx', CheckedPackage.bytes())
        AtomicInteger polls = new AtomicInteger()
        BooleanSupplier cancelled = switch (moment) {
            case Moment.BEFORE_START -> { { -> true } as BooleanSupplier }
            case Moment.PART_WAY -> { { -> polls.incrementAndGet() > CANCEL_AFTER_POLLS } as BooleanSupplier }
        }

        when:
        def result = FileContentInspection.inspectOfficePackage(
                new OfficePackageRequestBuilder().input(file).cancelled(cancelled).build())

        then:
        verifyAll {
            result == new OfficePackageInspection.Cancelled()
            !(result instanceof OfficePackageInspection.Checked)
            !(result instanceof OfficePackageInspection.Rejected)
        }

        where:
        moment << Moment.values()
    }

    def "the inspection result set is exactly checked rejected and cancelled"() {
        expect:
        OfficePackageInspection.permittedSubclasses*.simpleName.sort() == ['Cancelled', 'Checked', 'Rejected']
    }

    def "the relationship inventory follows the central directory order of the source parts, not the order of their relationship parts"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        OfficeFileFixtures.withDefaultType(parts, 'xml', 'application/xml')
        sourceOrder.each { parts["letters/${it}.xml".toString()] = OfficePackageFixtures.utf8("<${it}/>") }
        sourceOrder.reverse().each {
            parts["letters/_rels/${it}.xml.rels".toString()] = OfficePackageFixtures.relationshipsXml([
                ['link', OfficePackageFixtures.HYPERLINK_TYPE, "https://example.org/${it}".toString(), 'External']])
        }
        Path file = OfficePackageFixtures.write(directory, 'ordered.docx', OfficePackageFixtures.zip(parts))

        when:
        def result = FileContentInspection.inspectOfficePackage(new OfficePackageRequestBuilder().input(file).build())
        def partTargets = result.relationships()
                .findAll { it.origin() instanceof OfficePackageInspection.RelationshipOrigin.Part }
                *.target()*.target()*.toString()

        then:
        verifyAll {
            result instanceof OfficePackageInspection.Checked
            partTargets.size() == sourceOrder.size()
            partTargets == sourceOrder.collect { "https://example.org/${it}".toString() }
        }

        where:
        sourceOrder << [['zeta', 'alpha', 'mid'], ['mid', 'alpha', 'zeta']]
    }

    enum Moment { BEFORE_START, PART_WAY }
}
