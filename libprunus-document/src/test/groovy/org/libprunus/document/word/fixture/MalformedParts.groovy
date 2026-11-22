package org.libprunus.document.word.fixture

import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.apache.poi.xwpf.usermodel.XWPFDocument

final class MalformedParts {
    static final List<String> PART_NAMES = [
        'word/styles.xml',
        'word/footnotes.xml',
        'word/header1.xml',
        'word/numbering.xml',
        'word/settings.xml',
        'docProps/app.xml',
        'docProps/custom.xml',
        'docProps/core.xml'
    ]
    static final String NOT_WELL_FORMED = "<w:root xmlns:w='x'><unclosed>"

    private MalformedParts() {}

    static byte[] template(String partName) {
        byte[] valid = validTemplate(partName)
        replacing(valid, partName, NOT_WELL_FORMED)
    }

    static byte[] validTemplate(String partName) {
        switch (partName) {
            case 'word/styles.xml':
                return WordTemplateBuilder.template().withBuiltInStyles().paragraph('Notes {{name}}').build()
            case 'word/footnotes.xml':
                return WordTemplateBuilder.template().paragraph('Notes {{name}}').footnote('Remark').build()
            case 'word/header1.xml':
                return WordTemplateBuilder.template().paragraph('Notes {{name}}').header('Title').build()
            case 'word/numbering.xml':
                XWPFDocument document = OpenedDocuments.open(WordTemplateBuilder.template().paragraph('Notes {{name}}').build())
                document.createNumbering()
                return OpenedDocuments.write(document)
            case 'word/settings.xml':
            case 'docProps/app.xml':
            case 'docProps/core.xml':
                return WordTemplateBuilder.template().paragraph('Notes {{name}}').build()
            case 'docProps/custom.xml':
                XWPFDocument withProperties = OpenedDocuments.open(WordTemplateBuilder.template().paragraph('Notes {{name}}').build())
                withProperties.properties.customProperties.addProperty('Sample', 'x')
                return OpenedDocuments.write(withProperties)
            default:
                throw new IllegalArgumentException(partName)
        }
    }

    static byte[] replacing(byte[] archive, String partName, String content) {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        boolean replaced = false
        new ZipInputStream(new ByteArrayInputStream(archive)).withCloseable { input ->
            new ZipOutputStream(output).withCloseable { zip ->
                ZipEntry entry
                while ((entry = input.nextEntry) != null) {
                    byte[] bytes = input.readAllBytes()
                    zip.putNextEntry(new ZipEntry(entry.name))
                    replaced |= entry.name == partName
                    zip.write(entry.name == partName ? content.getBytes('UTF-8') : bytes)
                    zip.closeEntry()
                }
            }
        }
        assert replaced : "no part named ${partName}"
        output.toByteArray()
    }
}
