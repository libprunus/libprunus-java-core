package org.libprunus.file

import static org.libprunus.file.fixture.OfficeInventoryPackage.*

import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import org.libprunus.file.fixture.FileInspectionLimitsBuilder
import org.libprunus.file.fixture.OfficeInspectionDefaults
import org.libprunus.file.fixture.OfficeInspectionEntryPoint
import org.libprunus.file.fixture.OfficeInventoryPackage.Budget
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import org.libprunus.file.fixture.RefusalLog
import org.libprunus.file.fixture.RelationshipLoads
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageCountCapIntegrationSpec extends Specification {
    private static final int RELATIONSHIPS_PER_SOURCE_PART = OfficeInspectionDefaults.RELATIONSHIPS_PER_SOURCE
    private static final int RELATIONSHIPS_PER_PACKAGE = OfficeInspectionDefaults.RELATIONSHIPS_PER_PACKAGE
    private static final int CONTENT_TYPE_ENTRIES = OfficeInspectionDefaults.CONTENT_TYPE_ENTRIES
    private static final long GENEROUS_EXPANDED_BYTES = 64_000_000L
    private static final int FULL_SOURCE_PARTS_BESIDE_ROOT_AND_MAIN = RELATIONSHIPS_PER_PACKAGE / RELATIONSHIPS_PER_SOURCE_PART - 2

    enum Load { AT_BOUND, ONE_OVER }

    enum Source { ROOT, MAIN_PART }

    @TempDir Path directory
    @Shared private Map<List, byte[]> archives = new ConcurrentHashMap<>()

    private Path writeInventoryPackage(Budget budget, int count) {
        byte[] bytes = archives.computeIfAbsent([budget, count]) {
            packageBytes(budget, count, relationshipSources(budget, count))
        }
        OfficePackageFixtures.write(directory, "${PRIVATE_MARKER}.docx", bytes)
    }

    private OfficePackageInspection inspect(Map<String, byte[]> parts) {
        OfficePackageRequestBuilder.inspect(directory, OfficePackageFixtures.zip(parts),
                [limits: new FileInspectionLimitsBuilder().maximumExpandedBytes(GENEROUS_EXPANDED_BYTES).build()])
    }

    private static int recordsIn(Map<String, byte[]> parts, String name, String element) {
        (new String(parts[name], StandardCharsets.UTF_8) =~ "<${element} ").count
    }

    private static int surplus(Load load) {
        load == Load.ONE_OVER ? ONE_OVER : 0
    }

    def "relationships of one source part are accepted up to the per part bound and refused one beyond it"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        int declared = recordsIn(parts, '_rels/.rels', 'Relationship')
        int total = RELATIONSHIPS_PER_SOURCE_PART + surplus(load)
        switch (source) {
            case Source.ROOT -> RelationshipLoads.withRootRelationships(parts, total - declared)
            case Source.MAIN_PART -> RelationshipLoads.withMainRelationships(parts, total)
        }

        when:
        def result = inspect(parts)

        then:
        verifyAll {
            OfficePackageRequestBuilder.verdict(result) == verdict
            if (load == Load.AT_BOUND) {
                assert result instanceof OfficePackageInspection.Checked
                assert result.relationships().size() == total + (source == Source.MAIN_PART ? declared : 0)
            }
        }

        where:
        [source, load] << [Source.values().toList(), Load.values().toList()].combinations()
        verdict = load == Load.AT_BOUND ? 'CHECKED' : 'RELATIONSHIPS_UNREADABLE'
    }

    def "relationships of the whole package are accepted up to the package bound and refused one beyond it"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        RelationshipLoads.withRootRelationships(parts, RELATIONSHIPS_PER_SOURCE_PART - recordsIn(parts, '_rels/.rels', 'Relationship'))
        RelationshipLoads.withMainRelationships(parts, RELATIONSHIPS_PER_SOURCE_PART)
        (1..FULL_SOURCE_PARTS_BESIDE_ROOT_AND_MAIN).each {
            RelationshipLoads.withSourcePart(parts, "letters/part${it}.xml".toString(), RELATIONSHIPS_PER_SOURCE_PART)
        }
        if (load == Load.ONE_OVER) RelationshipLoads.withSourcePart(parts, 'letters/overflow.xml', ONE_OVER)

        when:
        def result = inspect(parts)

        then:
        verifyAll {
            OfficePackageRequestBuilder.verdict(result) == verdict
            if (load == Load.AT_BOUND) {
                assert result instanceof OfficePackageInspection.Checked
                assert result.relationships().size() == RELATIONSHIPS_PER_PACKAGE
            }
        }

        where:
        load << Load.values().toList()
        verdict = load == Load.AT_BOUND ? 'CHECKED' : 'RELATIONSHIPS_UNREADABLE'
    }

    def "default and override entries of the content type table are accepted up to the table bound and refused one beyond it"() {
        given:
        def parts = OfficePackageFixtures.wordParts()
        int declared = recordsIn(parts, '[Content_Types].xml', '(?:Default|Override)')
        RelationshipLoads.withTypeEntries(parts, CONTENT_TYPE_ENTRIES - declared + surplus(load))

        when:
        def result = inspect(parts)

        then:
        OfficePackageRequestBuilder.verdict(result) == verdict

        where:
        load << Load.values().toList()
        verdict = load == Load.AT_BOUND ? 'CHECKED' : 'XML_UNREADABLE'
    }

    def "the detector applies the configured #budget of #limit to a package with #count entries"() {
        given:
        Path file = writeInventoryPackage(budget, count)
        def limits = inspectionLimits(budget, limit)
        def logs = RefusalLog.capture()

        when:
        def result = OfficeInspectionEntryPoint.detect(file, limits)

        then:
        verifyAll {
            result == expected
            logs.refusals() == expectedLogs
            if (!expectedLogs.isEmpty()) assert logs.omits(PRIVATE_MARKER)
        }

        cleanup:
        logs?.close()

        where:
        [budget, limit, count] << configuredCaps()
        expected = count <= limit ? FileInspectionResult.MATCH : FileInspectionResult.MISMATCH
        expectedLogs = count <= limit ? [] : [budget.logLine()]
    }

    def "the request returns the complete ordered inventory within the configured #budget of #limit"() {
        given:
        Map<String, Integer> sources = relationshipSources(budget, count)
        Path file = writeInventoryPackage(budget, count)
        def limits = inspectionLimits(budget, limit)
        def logs = RefusalLog.capture()

        when:
        def result = OfficeInspectionEntryPoint.request(file, limits)

        then:
        result instanceof OfficePackageInspection.Checked
        verifyAll {
            result.relationships().size() == sources.values().sum()
            firstOutOfOrderRelationship(result.relationships(), sources) == -1
            logs.refusals() == []
        }

        cleanup:
        logs?.close()

        where:
        [budget, limit, count] << acceptedCaps()
    }

    def "the request refuses one entry above the configured #budget and returns no inventory"() {
        given:
        int count = SMALL_LIMIT + ONE_OVER
        Path file = writeInventoryPackage(budget, count)
        def limits = inspectionLimits(budget, SMALL_LIMIT)
        def logs = RefusalLog.capture()

        when:
        def result = OfficeInspectionEntryPoint.request(file, limits)

        then:
        verifyAll {
            result == new OfficePackageInspection.Rejected(budget.refusal)
            logs.refusals() == [budget.logLine()]
            logs.omits(PRIVATE_MARKER)
        }

        cleanup:
        logs?.close()

        where:
        budget << Budget.values().toList()
    }

    def "the default #budget on #entryPoint accepts #count only at the bound and logs any refusal without package data or the limit"() {
        given:
        Path file = writeInventoryPackage(budget, count)
        def limits = new FileInspectionLimitsBuilder().maximumExpandedBytes(GENEROUS_EXPANDED_BYTES).build()
        def logs = RefusalLog.capture()

        when:
        String verdict = entryPoint.inspect(file, limits)

        then:
        verifyAll {
            verdict == expected
            logs.refusals() == (surplus == 0 ? [] : [budget.logLine()])
            if (surplus != 0) {
                assert logs.omits(PRIVATE_MARKER)
                assert logs.omits(budget.defaultValue.toString())
            }
        }

        cleanup:
        logs?.close()

        where:
        [entryPoint, budget, surplus] << [OfficeInspectionEntryPoint.values().toList(),
            [Budget.ROOT_RELATIONSHIPS, Budget.PACKAGE_RELATIONSHIPS, Budget.CONTENT_TYPES], [0, ONE_OVER]].combinations()
        count = budget.defaultValue + surplus
        expected = surplus == 0 ? (entryPoint == OfficeInspectionEntryPoint.DETECTOR ? 'MATCH' : 'CHECKED') :
                (entryPoint == OfficeInspectionEntryPoint.DETECTOR ? 'MISMATCH' : budget.refusal.name())
    }

    private static int firstOutOfOrderRelationship(List<OfficePackageInspection.Relationship> relationships,
                                                     Map<String, Integer> sources) {
        int offset = 0
        for (def source : sources.entrySet()) {
            def origin = source.key == '/' ? new OfficePackageInspection.RelationshipOrigin.Root() :
                    new OfficePackageInspection.RelationshipOrigin.Part(URI.create(source.key))
            int firstExternal = source.key == '/' ? 1 : 0
            for (int index = 0; index < source.value; index++) {
                if (offset == relationships.size()) return offset
                def relationship = relationships[offset]
                boolean internal = index < firstExternal
                Class targetKind = internal ? OfficePackageInspection.RelationshipTarget.Internal :
                        OfficePackageInspection.RelationshipTarget.External
                if (relationship.origin() != origin || !targetKind.isInstance(relationship.target()) ||
                        relationship.type().toString() != (internal ? OfficePackageFixtures.OFFICE_DOCUMENT_TYPE : OfficePackageFixtures.HYPERLINK_TYPE) ||
                        relationship.target().target().toString() != (internal ? MAIN_ORIGIN : externalTarget(index - firstExternal))) {
                    return offset
                }
                offset++
            }
        }
        -1
    }

    private static FileInspectionLimits inspectionLimits(Budget budget, int limit) {
        def builder = new FileInspectionLimitsBuilder().maximumExpandedBytes(GENEROUS_EXPANDED_BYTES)
        builder."${budget.setting}"(limit)
        builder.build()
    }

    private static List<List> configuredCaps() {
        acceptedCaps() + Budget.values().collect { [it, SMALL_LIMIT, SMALL_LIMIT + ONE_OVER] }
    }

    private static List<List> acceptedCaps() {
        Budget.values().collectMany { budget ->
            int raised = budget.defaultValue + ONE_OVER
            [[budget, SMALL_LIMIT, SMALL_LIMIT], [budget, raised, raised]]
        }
    }
}
