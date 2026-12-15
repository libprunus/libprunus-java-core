package org.libprunus.document.word.fixture

import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.openxmlformats.schemas.officeDocument.x2006.docPropsVTypes.STVectorBaseType

final class BaseTemplates {
    static final String HYPERLINK_RELATIONSHIP = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink'
    static final String ATTACHED_TEMPLATE_RELATIONSHIP = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships/attachedTemplate'
    static final String ORPHAN_IMAGE = 'word/media/old.png'
    static final String ORPHAN_XML = 'word/orphan.xml'
    static final String TEMPLATE_TARGET = 'https://example.com/sample.dotm'
    static final String AUTHOR = 'Mira Quillfern'
    private static final String EDITOR = 'Oren Thistlewick'
    static final String COMPANY = 'Brindlequill Press'
    static final String APPLICATION = 'Quillgrove Writer'
    private static final String LABEL = 'Review copy'
    static final List<String> PLANTED_TEXTS = [
        AUTHOR, EDITOR, 'Status notes', 'Quarter items', 'alpha, beta', 'Notes on the review', COMPANY,
        'sample.dotm', 'example.com', 'en-GB', 'Final draft', 'urn:draft:1', '9.9', 'Draft memo', APPLICATION, '16.4321', 'Secret Heading',
        LABEL
    ]

    private BaseTemplates() {}

    static byte[] withMetadata(String bodyText, boolean attachTemplate = true) {
        XWPFDocument document = new XWPFDocument()
        document.createParagraph().createRun().setText(bodyText)
        def core = document.properties.coreProperties
        core.setCreator(AUTHOR)
        core.setLastModifiedByUser(EDITOR)
        core.setTitle('Status notes')
        core.setSubjectProperty('Quarter items')
        core.setKeywords('alpha, beta')
        core.setDescription('Notes on the review')
        core.setCategory('Summary')
        core.setRevision('7')
        core.setCreated('2020-01-02T03:04:05Z')
        core.setModified('2021-02-03T04:05:06Z')
        core.underlyingProperties.setLanguageProperty(Optional.of('en-GB'))
        core.underlyingProperties.setContentStatusProperty(Optional.of('Final draft'))
        core.underlyingProperties.setIdentifierProperty(Optional.of('urn:draft:1'))
        core.underlyingProperties.setVersionProperty(Optional.of('9.9'))
        core.underlyingProperties.setContentTypeProperty(Optional.of('Draft memo'))
        core.underlyingProperties.setLastPrintedProperty(Optional.of(new Date(0L)))
        document.properties.customProperties.addProperty('Label', LABEL)
        def extended = document.properties.extendedProperties.underlyingProperties
        extended.setCompany(COMPANY)
        extended.setManager(EDITOR)
        extended.setTemplate('sample.dotm')
        extended.setHyperlinkBase('https://example.com/base/')
        extended.setApplication(APPLICATION)
        extended.setAppVersion('16.4321')
        extended.setPages(12)
        extended.setWords(3456)
        extended.setCharacters(23456)
        extended.setTotalTime(77)
        def titles = extended.addNewTitlesOfParts().addNewVector()
        titles.setBaseType(STVectorBaseType.LPSTR)
        titles.setSize(1)
        titles.addLpstr('Secret Heading')
        document.package.addThumbnail('thumbnail.jpeg', new ByteArrayInputStream([1, 2, 3, 4] as byte[]))
        if (attachTemplate) {
            document.settings.packagePart.addExternalRelationship(TEMPLATE_TARGET, ATTACHED_TEMPLATE_RELATIONSHIP)
        }
        write(document)
    }

    static byte[] withOrphanMembers(String bodyText) {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        new ZipInputStream(new ByteArrayInputStream(WordTemplateBuilder.template().paragraph(bodyText).build())).withCloseable { input ->
            new ZipOutputStream(output).withCloseable { zip ->
                ZipEntry entry
                while ((entry = input.nextEntry) != null) {
                    byte[] content = input.readAllBytes()
                    if (entry.name == '[Content_Types].xml') {
                        content = new String(content, 'UTF-8').replace('</Types>',
                                '<Default Extension="png" ContentType="image/png"/>' +
                                '<Override PartName="/' + ORPHAN_XML + '" ContentType="application/xml"/></Types>').getBytes('UTF-8')
                    }
                    zip.putNextEntry(new ZipEntry(entry.name))
                    zip.write(content)
                    zip.closeEntry()
                }
                zip.putNextEntry(new ZipEntry(ORPHAN_IMAGE))
                zip.write([1, 2, 3, 4] as byte[])
                zip.closeEntry()
                zip.putNextEntry(new ZipEntry(ORPHAN_XML))
                zip.write('<orphan>unreachable</orphan>'.getBytes('UTF-8'))
                zip.closeEntry()
            }
        }
        output.toByteArray()
    }

    private static byte[] write(XWPFDocument document) {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        document.withCloseable { it.write(output) }
        output.toByteArray()
    }
}
