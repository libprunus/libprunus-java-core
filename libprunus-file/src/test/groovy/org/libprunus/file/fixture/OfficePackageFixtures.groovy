package org.libprunus.file.fixture

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream

final class OfficePackageFixtures {
    static final String WORD_NAMESPACE = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'
    static final String RELATIONSHIP_NAMESPACE = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
    static final String OFFICE_DOCUMENT_TYPE = RELATIONSHIP_NAMESPACE + '/officeDocument'
    static final String HYPERLINK_TYPE = RELATIONSHIP_NAMESPACE + '/hyperlink'
    static final String CORE_PROPERTIES_TYPE = 'http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties'
    static final String CORE_PROPERTIES_CONTENT_TYPE = 'application/vnd.openxmlformats-package.core-properties+xml'
    static final String MAIN_PART = 'letters/main.xml'
    static final String MAIN_RELATIONSHIPS_PART = 'letters/_rels/main.xml.rels'
    static final String CORE_PART = 'docProps/core.xml'

    static Map<String, byte[]> wordParts() {
        new LinkedHashMap<String, byte[]>(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD))
    }

    static Map<String, byte[]> withMainBody(Map<String, byte[]> parts, String body) {
        parts[MAIN_PART] = utf8("<document xmlns=\"${WORD_NAMESPACE}\" xmlns:r=\"${RELATIONSHIP_NAMESPACE}\">${body}</document>")
        parts
    }

    static Map<String, byte[]> withMainRelationships(Map<String, byte[]> parts, List<List<String>> records) {
        parts[MAIN_RELATIONSHIPS_PART] = relationshipsXml(records)
        parts
    }

    static Map<String, byte[]> withRootRelationship(Map<String, byte[]> parts, String id, String type, String target) {
        String existing = new String(parts['_rels/.rels'], StandardCharsets.UTF_8)
        parts['_rels/.rels'] = utf8(existing.replace('</Relationships>',
                "<Relationship Id=\"${id}\" Type=\"${type}\" Target=\"${target}\"/></Relationships>"))
        parts
    }

    static Map<String, byte[]> withCoreProperties(Map<String, byte[]> parts, String xml) {
        String types = new String(parts['[Content_Types].xml'], StandardCharsets.UTF_8)
        parts['[Content_Types].xml'] = utf8(types.replace('</Types>',
                "<Override PartName=\"/${CORE_PART}\" ContentType=\"${CORE_PROPERTIES_CONTENT_TYPE}\"/></Types>"))
        withRootRelationship(parts, 'metadata', CORE_PROPERTIES_TYPE, CORE_PART)
        parts[CORE_PART] = utf8(xml)
        parts
    }

    static byte[] relationshipsXml(List<List<String>> records) {
        String body = records.collect { id, type, target, mode ->
            "<Relationship Id=\"${id}\" Type=\"${type}\" Target=\"${target}\"" +
                    (mode == null ? '' : " TargetMode=\"${mode}\"") + '/>'
        }.join()
        utf8("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">${body}</Relationships>")
    }

    static byte[] zip(Map<String, byte[]> parts) {
        OfficeFileFixtures.zip(parts)
    }

    static Path write(Path directory, String name, byte[] bytes) {
        Files.write(directory.resolve(name), bytes)
    }

    static long memberBytes(byte[] zipBytes) {
        long total = 0
        new ZipInputStream(new ByteArrayInputStream(zipBytes)).withCloseable { zip ->
            while (zip.nextEntry != null) total += zip.readAllBytes().length
        }
        total
    }

    static byte[] withMismatchedLocalName(byte[] zipBytes) {
        byte[] patched = zipBytes.clone()
        patched[30] = (byte) '#'
        patched
    }

    static byte[] utf8(String text) {
        text.getBytes(StandardCharsets.UTF_8)
    }
}
