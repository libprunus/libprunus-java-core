package org.libprunus.document.word.fixture

import java.nio.charset.StandardCharsets
import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

final class SentinelXml {
    static final String SENTINEL = '@@container@@'
    private static final Pattern SENTINEL_RUN = ~/<w:r>(?:<w:rPr>.*?<\/w:rPr>)?<w:t[^>]*>@@container@@<\/w:t><\/w:r>/
    private static final Pattern SENTINEL_PARAGRAPH = ~/<w:p>(?:(?!<\/w:p>).)*@@container@@.*?<\/w:p>/

    private SentinelXml() {}

    // POI's high-level API cannot build these shapes, so the host is replaced by raw WordprocessingML.
    static byte[] replaceRun(byte[] docx, String raw) {
        replace(docx, SENTINEL_RUN, raw)
    }

    static byte[] replaceParagraph(byte[] docx, String raw) {
        replace(docx, SENTINEL_PARAGRAPH, raw)
    }

    private static byte[] replace(byte[] docx, Pattern host, String raw) {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        new ZipInputStream(new ByteArrayInputStream(docx)).withCloseable { ZipInputStream input ->
            new ZipOutputStream(output).withCloseable { ZipOutputStream zip ->
                def entry
                while ((entry = input.nextEntry) != null) {
                    byte[] content = input.readAllBytes()
                    if (entry.name == 'word/document.xml') {
                        String xml = new String(content, StandardCharsets.UTF_8)
                        if (!host.matcher(xml).find()) throw new IllegalStateException('sentinel host not found')
                        content = host.matcher(xml).replaceFirst(Matcher.quoteReplacement(raw)).getBytes(StandardCharsets.UTF_8)
                    }
                    zip.putNextEntry(new ZipEntry(entry.name))
                    zip.write(content)
                    zip.closeEntry()
                }
            }
        }
        output.toByteArray()
    }
}
