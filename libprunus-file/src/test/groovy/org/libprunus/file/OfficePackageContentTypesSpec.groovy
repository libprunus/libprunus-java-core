package org.libprunus.file


import org.libprunus.file.fixture.OfficeInspectionDefaults
import spock.lang.Specification

class OfficePackageContentTypesSpec extends Specification {
    private static final String NAMESPACE = 'http://schemas.openxmlformats.org/package/2006/content-types'
    private static final OfficePackageInspection.Rejected UNREADABLE = XmlProbe.rejection(OfficePackageRefusal.XML_UNREADABLE)
    private static final int DEFAULT_ENTRY_LIMIT = OfficeInspectionDefaults.CONTENT_TYPE_ENTRIES

    private static String types(String body, String namespace = NAMESPACE, String root = 'Types') {
        "<${root} xmlns=\"${namespace}\">${body}</${root}>"
    }

    private static OfficePackageContentTypes read(String xml) {
        def result = OfficePackageContentTypes.withMaximumEntries(FileInspectionLimits.DEFAULT_OFFICE_CONTENT_TYPE_ENTRIES)
        XmlProbe.reader().read(XmlProbe.stream(xml), OfficePackageXml.Form.CONTENT_TYPES, result::readElement)
        result
    }

    def "an override wins over the default of its extension and keys are matched without regard to case"() {
        given:
        def parsed = read(types('''
            <Default Extension="XML" ContentType="Application/Default+xml"/>
            <Override PartName="/Letters/Main.xml" ContentType="application/Main+xml"/>'''))

        expect:
        verifyAll {
            parsed.requiredTypeOf('letters/main.xml') == 'application/main+xml'
            parsed.requiredTypeOf('letters/other.xml') == 'application/default+xml'
            parsed.requiredTypeOf('a.XML'.toLowerCase()) == 'application/default+xml'
        }
    }

    def "a part without an override or a default extension has no content type and is refused as unreadable"() {
        given:
        def parsed = read(types('<Default Extension="png" ContentType="image/png"/>'))

        expect:
        (XmlProbe.outcome { parsed.requiredTypeOf(key) } == null) == typed

        where:
        key           || typed
        'a.png'       || true
        '.png'        || true
        'a.jpg'       || false
        'noextension' || false
        'dir.png/a'   || false
    }

    def "a missing content type is reported as unreadable XML"() {
        expect:
        XmlProbe.outcome { OfficePackageContentTypes.withMaximumEntries(FileInspectionLimits.DEFAULT_OFFICE_CONTENT_TYPE_ENTRIES).requiredTypeOf('a.xml') } == UNREADABLE
    }

    def "classifies a content type as XML exactly for application xml, text xml and plus xml types"() {
        expect:
        OfficePackageContentTypes.isXml(type) == xml

        where:
        type                                  || xml
        'application/xml'                     || true
        'text/xml'                            || true
        'application/vnd.example+xml'         || true
        '+xml'                                || true
        'image/jpeg'                          || false
        'application/octet-stream'            || false
        'application/xmlx'                    || false
        'text/xmlish'                         || false
        'application/vnd.openxmlformats-officedocument.vmldrawing' || false
        'application/xml+json'                || false
        ''                                    || false
    }

    def "refuses a document that is not a content types document, or whose elements are misplaced"() {
        expect:
        XmlProbe.outcome { read(xml) } == UNREADABLE

        where:
        xml << [
            types('', 'urn:other'),
            types('', NAMESPACE, 'Other'),
            types('<Default xmlns="urn:other" Extension="a" ContentType="a/b"/>'),
            types('<Other Extension="a" ContentType="a/b"/>'),
            types('<Default Extension="a" ContentType="a/b"><Default Extension="b" ContentType="a/b"/></Default>')
        ]
    }

    def "refuses an element missing or emptying a required attribute or carrying an invalid value"() {
        expect:
        XmlProbe.outcome { read(types(body)) } == UNREADABLE

        where:
        body << [
            '<Default Extension="a"/>',
            '<Default ContentType="a/b"/>',
            '<Default Extension="" ContentType="a/b"/>',
            '<Default Extension="a" ContentType=""/>',
            '<Default Extension="a" ContentType="text"/>',
            '<Default Extension="a" ContentType="a/b/c"/>',
            '<Default Extension="a" ContentType="a /b"/>',
            '<Default Extension="a" ContentType="/b"/>',
            '<Default Extension="a" ContentType="a/"/>',
            '<Default Extension="a.b" ContentType="a/b"/>',
            '<Default Extension="a b" ContentType="a/b"/>',
            '<Override ContentType="a/b"/>',
            '<Override PartName="" ContentType="a/b"/>',
            '<Override PartName="/a b" ContentType="a/b"/>',
            '<Override PartName="relative.xml" ContentType="a/b"/>',
            '<Override PartName="/a/../b" ContentType="a/b"/>',
            '<Override PartName="/a.xml"/>'
        ]
    }

    def "the default combined cap leaves the last allowed default readable and never retains the excess override"() {
        given:
        String first = '<Override PartName="/special.xml" ContentType="application/xml"/>'
        String defaults = (1..<DEFAULT_ENTRY_LIMIT).collect { index ->
            "<Default Extension=\"entry${index}\" ContentType=\"image/png\"/>"
        }.join()
        String overflow = '<Override PartName="/excess.xml" ContentType="text/xml"/>'
        String xml = types(first + defaults + overflow)
        def contentTypes = OfficePackageContentTypes.withMaximumEntries(FileInspectionLimits.DEFAULT_OFFICE_CONTENT_TYPE_ENTRIES)

        when:
        def refusal = XmlProbe.outcome {
            XmlProbe.reader().read(XmlProbe.stream(xml), OfficePackageXml.Form.CONTENT_TYPES, contentTypes::readElement)
        }

        then:
        verifyAll {
            refusal == UNREADABLE
            contentTypes.requiredTypeOf('special.xml') == 'application/xml'
            contentTypes.requiredTypeOf("image.entry${DEFAULT_ENTRY_LIMIT - 1}") == 'image/png'
            XmlProbe.outcome { contentTypes.requiredTypeOf('excess.xml') } == UNREADABLE
        }
    }

    def "accepts every character of a media type token and of an extension"() {
        when:
        def parsed = read(types("<Default Extension=\"${extension}\" ContentType=\"${type.replace("&", "&amp;")}\"/>"))

        then:
        parsed.requiredTypeOf("a.${extension.toLowerCase()}") == type.toLowerCase()

        where:
        extension     | type
        'Az09_~-'     | "A!#\$%&'*+.^_`|~-9/z!#\$%&'*+.^_`|~-0"
    }

    def "a manifest parser refuses a content type #shape without retaining the invalid declaration"() {
        given:
        String body = '<Default Extension="bin" ContentType="application/octet-stream"/>' +
                "<Override PartName=\"/sample.bin\" ContentType=\"${type}\"/>"
        def contentTypes = OfficePackageContentTypes.withMaximumEntries(FileInspectionLimits.DEFAULT_OFFICE_CONTENT_TYPE_ENTRIES)

        when:
        def refusal = XmlProbe.outcome {
            XmlProbe.reader().read(XmlProbe.stream(types(body)), OfficePackageXml.Form.CONTENT_TYPES, contentTypes::readElement)
        }

        then:
        verifyAll {
            refusal == UNREADABLE
            contentTypes.requiredTypeOf('sample.bin') == 'application/octet-stream'
        }

        where:
        shape                   | type
        'with a parameter'      | 'image/jpeg;quality=standard'
        'with internal spacing' | 'image/ jpeg'
    }

    def "refuses a duplicate default extension even in another case and a duplicate override"() {
        expect:
        XmlProbe.outcome { read(types(body)) } == UNREADABLE

        where:
        body << [
            '<Default Extension="a" ContentType="a/b"/><Default Extension="A" ContentType="c/d"/>',
            '<Override PartName="/a.xml" ContentType="a/b"/><Override PartName="/A.XML" ContentType="c/d"/>'
        ]
    }

    def "an override and a default for the same name do not collide"() {
        when:
        def parsed = read(types('<Default Extension="a" ContentType="a/b"/><Override PartName="/x.a" ContentType="c/d"/>'))

        then:
        parsed.requiredTypeOf('x.a') == 'c/d'
        parsed.requiredTypeOf('y.a') == 'a/b'
    }

    def "an empty content types document is accepted and types nothing"() {
        when:
        def parsed = read(types(''))

        then:
        XmlProbe.outcome { parsed.requiredTypeOf('a.xml') } == UNREADABLE
    }
}
