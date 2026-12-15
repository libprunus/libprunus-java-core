package org.libprunus.file.fixture

import java.nio.charset.StandardCharsets

final class RelationshipLoads {
    static final String EXTERNAL_TARGET = 'https://example.org/page'
    static final String XML_CONTENT_TYPE = 'application/xml'

    static String records(int count, String idPrefix) {
        def records = new StringBuilder(count * 120)
        for (int index = 0; index < count; index++) {
            records << "<Relationship Id=\"${idPrefix}${index}\" Type=\"${OfficePackageFixtures.HYPERLINK_TYPE}\" " +
                    "Target=\"${EXTERNAL_TARGET}\" TargetMode=\"External\"/>"
        }
        records.toString()
    }

    static Map<String, byte[]> withRootRelationships(Map<String, byte[]> parts, int count) {
        String existing = new String(parts['_rels/.rels'], StandardCharsets.UTF_8)
        parts['_rels/.rels'] = OfficePackageFixtures.utf8(existing.replace('</Relationships>', records(count, 'root') + '</Relationships>'))
        parts
    }

    static Map<String, byte[]> withMainRelationships(Map<String, byte[]> parts, int count) {
        parts[OfficePackageFixtures.MAIN_RELATIONSHIPS_PART] = relationshipsPart(count)
        parts
    }

    static Map<String, byte[]> withSourcePart(Map<String, byte[]> parts, String name, int count) {
        withXmlDefault(parts)
        parts[name] = OfficePackageFixtures.utf8('<part/>')
        parts[relationshipsMember(name)] = relationshipsPart(count)
        parts
    }

    static String relationshipsMember(String name) {
        int slash = name.lastIndexOf('/')
        name.substring(0, slash + 1) + '_rels/' + name.substring(slash + 1) + '.rels'
    }

    static Map<String, byte[]> withTypeEntries(Map<String, byte[]> parts, int count) {
        String entries = (0..<count).collect { "<Default Extension=\"e${it}\" ContentType=\"image/png\"/>" }.join()
        String types = new String(parts['[Content_Types].xml'], StandardCharsets.UTF_8)
        parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(types.replace('</Types>', entries + '</Types>'))
        parts
    }

    private static Map<String, byte[]> withXmlDefault(Map<String, byte[]> parts) {
        String types = new String(parts['[Content_Types].xml'], StandardCharsets.UTF_8)
        if (!types.contains('Extension="xml"')) {
            parts['[Content_Types].xml'] = OfficePackageFixtures.utf8(types.replace('</Types>',
                    "<Default Extension=\"xml\" ContentType=\"${XML_CONTENT_TYPE}\"/></Types>"))
        }
        parts
    }

    private static byte[] relationshipsPart(int count) {
        OfficePackageFixtures.utf8('<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
                records(count, 'link') + '</Relationships>')
    }
}
