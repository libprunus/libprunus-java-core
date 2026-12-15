package org.libprunus.document.word.body.fixture

import org.libprunus.document.word.fixture.MalformedParts
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.WordTemplateBuilder

final class BodyPackages {
    private BodyPackages() {}

    static byte[] containing(String content, String styles = '', String numbering = '') {
        String document = """<w:document xmlns:w="${OpenedDocuments.WORD_NAMESPACE}"
                xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006"
                xmlns:extra="urn:unsupported"><w:body>${content}</w:body></w:document>"""
        byte[] template = WordTemplateBuilder.template().paragraph('Original').header('Running title').build()
        if (styles || numbering) {
            template = OpenedDocuments.open(template).withCloseable { opened ->
                if (styles) opened.createStyles()
                if (numbering) opened.createNumbering()
                OpenedDocuments.write(opened)
            }
        }
        if (styles) template = definitions(template, 'styles', styles)
        if (numbering) template = definitions(template, 'numbering', numbering)
        MalformedParts.replacing(template, 'word/document.xml', document)
    }

    private static byte[] definitions(byte[] template, String name, String elements) {
        String content = "<w:${name} xmlns:w='${OpenedDocuments.WORD_NAMESPACE}'>${elements}</w:${name}>"
        MalformedParts.replacing(template, "word/${name}.xml", content)
    }

    static String run(String text) {
        "<w:r><w:t>${text}</w:t></w:r>"
    }

    static String paragraph(String text) {
        "<w:p>${run(text)}</w:p>"
    }

    static String field(String boundary) {
        "<w:r><w:fldChar w:fldCharType='${boundary}'/></w:r>"
    }
}
