package org.libprunus.file.fixture

import java.nio.charset.StandardCharsets
import org.libprunus.file.OfficePackageRefusal

final class OfficeInventoryPackage {
    private static final int RELATIONSHIPS_PER_SOURCE_PART = OfficeInspectionDefaults.RELATIONSHIPS_PER_SOURCE
    private static final int RELATIONSHIPS_PER_PACKAGE = OfficeInspectionDefaults.RELATIONSHIPS_PER_PACKAGE
    private static final int CONTENT_TYPE_ENTRIES = OfficeInspectionDefaults.CONTENT_TYPE_ENTRIES
    static final int ONE_OVER = 1
    static final int SMALL_LIMIT = 2
    private static final String ROOT_MEMBER = '_rels/.rels'
    private static final String TYPES_MEMBER = '[Content_Types].xml'
    static final String PRIVATE_MARKER = 'private-inventory-sample'
    static final String MAIN_ORIGIN = '/' + OfficePackageFixtures.MAIN_PART

    static byte[] packageBytes(Budget budget, int count, Map<String, Integer> sources) {
        def parts = OfficePackageFixtures.wordParts()
        sources.each { origin, relationships ->
            String member
            if (origin == '/') {
                if (relationships == 1) return
                RelationshipLoads.withRootRelationships(parts, relationships - 1)
                member = ROOT_MEMBER
            } else if (origin == MAIN_ORIGIN) {
                RelationshipLoads.withMainRelationships(parts, relationships)
                member = OfficePackageFixtures.MAIN_RELATIONSHIPS_PART
            } else {
                String part = origin.substring(1)
                RelationshipLoads.withSourcePart(parts, part, relationships)
                member = RelationshipLoads.relationshipsMember(part)
            }
            String xml = new String(parts[member], StandardCharsets.UTF_8)
            def numbered = xml.replaceAll(/Id="(?:root|link)(\d+)"([^>]*?)Target="[^"]*"/) {
                ignored, index, attributes -> "Id=\"${PRIVATE_MARKER}${index}\"${attributes}Target=\"${externalTarget(index)}\""
            }
            assert numbered != xml
            parts[member] = OfficePackageFixtures.utf8(numbered)
        }
        if (budget == Budget.CONTENT_TYPES) {
            RelationshipLoads.withTypeEntries(parts, count - 1)
            parts['letters/default.e0'] = OfficePackageFixtures.utf8('typed by the default')
            if (count > SMALL_LIMIT) {
                String xml = new String(parts[TYPES_MEMBER], StandardCharsets.UTF_8)
                String extension = "e${count - 2}"
                String lastPart = "letters/${PRIVATE_MARKER}.${extension}"
                String replaced = xml.replace("<Default Extension=\"${extension}\" ContentType=\"image/png\"/>",
                        "<Override PartName=\"/${lastPart}\" ContentType=\"application/xml\"/>")
                assert replaced != xml
                parts[TYPES_MEMBER] = OfficePackageFixtures.utf8(replaced)
                parts[lastPart] = OfficePackageFixtures.utf8('<last/>')
            }
        }
        OfficePackageFixtures.zip(parts)
    }

    static Map<String, Integer> relationshipSources(Budget budget, int count) {
        switch (budget) {
            case Budget.ROOT_RELATIONSHIPS: return ['/' : count, (MAIN_ORIGIN): SMALL_LIMIT]
            case Budget.PART_RELATIONSHIPS: return ['/' : SMALL_LIMIT, (MAIN_ORIGIN): count]
            case Budget.CONTENT_TYPES: return ['/' : 1]
            case Budget.PACKAGE_RELATIONSHIPS:
                int root = Math.min(count - 1, RELATIONSHIPS_PER_SOURCE_PART)
                int main = Math.min(count - root, RELATIONSHIPS_PER_SOURCE_PART)
                Map<String, Integer> sources = ['/' : root, (MAIN_ORIGIN): main]
                int remaining = count - root - main
                for (int index = 1; remaining > 0; index++) {
                    int load = Math.min(remaining, RELATIONSHIPS_PER_SOURCE_PART)
                    sources["/letters/part${index}.xml".toString()] = load
                    remaining -= load
                }
                return sources
        }
    }

    static String externalTarget(Object index) {
        "${RelationshipLoads.EXTERNAL_TARGET}/${PRIVATE_MARKER}/${index}"
    }

    enum Budget {
        ROOT_RELATIONSHIPS('maximumOfficeRelationshipsPerSource', RELATIONSHIPS_PER_SOURCE_PART, 'relationships-per-source', OfficePackageRefusal.RELATIONSHIPS_UNREADABLE),
        PART_RELATIONSHIPS('maximumOfficeRelationshipsPerSource', RELATIONSHIPS_PER_SOURCE_PART, 'relationships-per-source', OfficePackageRefusal.RELATIONSHIPS_UNREADABLE),
        PACKAGE_RELATIONSHIPS('maximumOfficeRelationshipsPerPackage', RELATIONSHIPS_PER_PACKAGE, 'relationships-per-package', OfficePackageRefusal.RELATIONSHIPS_UNREADABLE),
        CONTENT_TYPES('maximumOfficeContentTypeEntries', CONTENT_TYPE_ENTRIES, 'content-type-entries', OfficePackageRefusal.XML_UNREADABLE)

        final String setting
        final int defaultValue
        final String rule
        final OfficePackageRefusal refusal

        Budget(String setting, int defaultValue, String rule, OfficePackageRefusal refusal) {
            this.setting = setting
            this.defaultValue = defaultValue
            this.rule = rule
            this.refusal = refusal
        }

        String logLine() {
            "FINE Office inspection refused: rule=${rule} stage=${this == CONTENT_TYPES ? 'content-types' : 'relationships'}"
        }
    }
}
