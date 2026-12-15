package org.libprunus.file

import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.stream.XMLStreamReader
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageXmlSpec extends Specification {
    private static final OfficePackageXml.Form PART = OfficePackageXml.Form.PART
    private static final URI UNRESOLVABLE_DTD = URI.create('http://example.invalid/definitions.dtd')
    private static final URI TEMP_FILE_URI = Path.of(System.getProperty('java.io.tmpdir')).resolve('xml-entity-never-read.txt').toUri()

    @TempDir Path directory

    private static List<String> visit(String xml, OfficePackageXml.Form form = PART, Map options = [:]) {
        List<String> seen = []
        XmlProbe.reader(options).read(XmlProbe.stream(xml), form, { XMLStreamReader reader, int depth ->
            seen << "${depth}:${reader.localName}".toString()
        } as OfficePackageXml.Elements)
        seen
    }

    def "reports every start element with its depth in document order"() {
        expect:
        visit('<a xmlns="urn:x"><b/><c><d/></c></a>') == ['1:a', '2:b', '2:c', '3:d']
    }

    def "refuses malformed XML with the reason of the form it is read as"() {
        expect:
        XmlProbe.outcome { visit('<a><b></a>', form) } == XmlProbe.rejection(reason)

        where:
        form                                       || reason
        PART                                       || OfficePackageRefusal.XML_UNREADABLE
        OfficePackageXml.Form.CONTENT_TYPES        || OfficePackageRefusal.XML_UNREADABLE
        OfficePackageXml.Form.RELATIONSHIPS        || OfficePackageRefusal.RELATIONSHIPS_UNREADABLE
    }

    def "refuses any document type declaration and never loads an external resource"() {
        expect:
        XmlProbe.outcome { visit(xml) } == XmlProbe.rejection(OfficePackageRefusal.XML_DTD_FORBIDDEN)

        where:
        xml << [
            '<!DOCTYPE a><a/>',
            '<!DOCTYPE a [<!ENTITY e "x">]><a>&e;</a>',
            '<!DOCTYPE a SYSTEM "' + UNRESOLVABLE_DTD + '"><a/>',
            '<!DOCTYPE a [<!ENTITY e SYSTEM "' + TEMP_FILE_URI + '">]><a>&e;</a>'
        ]
    }

    def "refuses an undeclared entity reference as unreadable"() {
        expect:
        XmlProbe.outcome { visit('<a>&undeclared;</a>') } == XmlProbe.rejection(OfficePackageRefusal.XML_UNREADABLE)
    }

    def "accepts the predefined entities and character references"() {
        expect:
        visit('<a>&amp;&lt;&gt;&quot;&apos;&#65;</a>') == ['1:a']
    }

    def "refuses an XInclude element as unreadable and keeps ordinary namespaces"() {
        expect:
        XmlProbe.outcome { visit('<a xmlns:xi="http://www.w3.org/2001/XInclude"><xi:include href="x.xml"/></a>') } ==
                XmlProbe.rejection(OfficePackageRefusal.XML_UNREADABLE)
        visit('<a xmlns:xi="http://www.w3.org/2001/XInclude"><b/></a>') == ['1:a', '2:b']
    }

    def "allows elements down to the depth bound and refuses the first one beyond it"() {
        expect:
        visit('<a><b><c/></b></a>', PART, [depth: 3]).size() == 3
        XmlProbe.outcome { visit('<a><b><c/></b></a>', PART, [depth: 2]) } == XmlProbe.rejection(OfficePackageRefusal.XML_STRUCTURE)
        XmlProbe.outcome { visit('<a/>', PART, [depth: 0]) } == XmlProbe.rejection(OfficePackageRefusal.XML_STRUCTURE)
        visit('<a/>', PART, [depth: 1]) == ['1:a']
    }

    def "an unbounded depth accepts a nesting far beyond the platform parser default"() {
        given:
        int nesting = 300

        expect:
        visit('<a>' * nesting + '</a>' * nesting, PART, [depth: Integer.MAX_VALUE]).size() == nesting
        XmlProbe.outcome { visit('<a>' * nesting + '</a>' * nesting, PART, [depth: nesting - 1]) } == XmlProbe.rejection(OfficePackageRefusal.XML_STRUCTURE)
    }

    def "sibling elements at the bound do not accumulate depth"() {
        expect:
        visit('<a><b/><b/><b/></a>', PART, [depth: 2]).size() == 4
    }

    def "counts one node per element and attribute and one per text run, refusing exactly beyond the bound"() {
        expect:
        (XmlProbe.outcome { visit(xml, PART, [nodes: nodes]) } == null) == accepted

        where:
        xml                                 | nodes || accepted
        '<a/>'                              | 1     || true
        '<a/>'                              | 0     || false
        '<a x="1" y="2"/>'                  | 3     || true
        '<a x="1" y="2"/>'                  | 2     || false
        '<a>t</a>'                          | 2     || true
        '<a>t</a>'                          | 1     || false
        '<a>a&amp;b&lt;c</a>'               | 2     || true
        '<a>a&amp;b&lt;c</a>'               | 1     || false
        '<a>t<!--c-->t</a>'                 | 3     || true
        '<a>t<!--c-->t</a>'                 | 2     || false
        '<a>t<?p q?>t</a>'                  | 3     || true
        '<a>t<?p q?>t</a>'                  | 2     || false
        '<a>t<b/>t</a>'                     | 4     || true
        '<a>t<b/>t</a>'                     | 3     || false
        '<a><![CDATA[x]]></a>'              | 2     || true
        '<a><![CDATA[x]]></a>'              | 1     || false
        '<a><b/><b/></a>'                   | 3     || true
        '<a><b/><b/></a>'                   | 2     || false
        '<a><!--only a comment--></a>'      | 1     || true
        '<a></a>'                           | 1     || true
        '<a><![CDATA[]]></a>'               | 1     || true
        '<a><![CDATA[]]>t</a>'              | 2     || true
        '<a><![CDATA[]]>t</a>'              | 1     || false
    }

    def "text in a content types or relationships document must be whitespace while a part may hold any text"() {
        expect:
        (XmlProbe.outcome { visit(xml, form) } == null) == accepted

        where:
        xml                          | form                                 || accepted
        '<a>text</a>'                | PART                                 || true
        '<a> \n\t </a>'              | OfficePackageXml.Form.CONTENT_TYPES  || true
        '<a>text</a>'                | OfficePackageXml.Form.CONTENT_TYPES  || false
        '<a> \n </a>'                | OfficePackageXml.Form.RELATIONSHIPS  || true
        '<a>text</a>'                | OfficePackageXml.Form.RELATIONSHIPS  || false
        '<a><![CDATA[x]]></a>'       | OfficePackageXml.Form.CONTENT_TYPES  || false
        '<a><![CDATA[x]]></a>'       | OfficePackageXml.Form.RELATIONSHIPS  || false
        '<a><![CDATA[ ]]></a>'       | OfficePackageXml.Form.RELATIONSHIPS  || true
        '<a><![CDATA[]]></a>'        | OfficePackageXml.Form.RELATIONSHIPS  || true
    }

    def "a CDATA section with text inside a relationships document is refused as unreadable relationships"() {
        expect:
        XmlProbe.outcome { visit('<a><![CDATA[x]]></a>', OfficePackageXml.Form.RELATIONSHIPS) } == XmlProbe.rejection(OfficePackageRefusal.RELATIONSHIPS_UNREADABLE)
    }

    def "stops at the first event after the cancellation signal and hands no further element to the callback"() {
        given:
        def polls = new AtomicInteger()
        def seen = []

        when:
        XmlProbe.reader([cancelled: { polls.incrementAndGet() > 2 }]).read(
                XmlProbe.stream('<a><b/><c/><d/></a>'), PART,
                { XMLStreamReader reader, int depth -> seen << reader.localName } as OfficePackageXml.Elements)

        then:
        OfficePackageAbort stopped = thrown()
        stopped.result() == new OfficePackageInspection.Cancelled()
        seen.size() < 4
    }

    def "an abort raised while the parser reads its input is rethrown as that abort, even when wrapped"() {
        given:
        def input = new InputStream() {
            int count

            @Override
            int read() {
                throw new IOException(new IOException(new OfficePackageAbort.Cancelled()))
            }

            @Override
            int read(byte[] bytes, int offset, int length) {
                if (count++ == 0) {
                    byte[] head = '<a>'.bytes
                    System.arraycopy(head, 0, bytes, offset, head.length)
                    return head.length
                }
                throw new IOException(new IOException(new OfficePackageAbort.Cancelled()))
            }
        }

        when:
        XmlProbe.reader().read(input, PART, { XMLStreamReader reader, int depth -> } as OfficePackageXml.Elements)

        then:
        OfficePackageAbort stopped = thrown()
        stopped.result() == new OfficePackageInspection.Cancelled()
    }

    def "an input failure that carries no abort is reported as unreadable XML"() {
        given:
        def input = new InputStream() {
            @Override
            int read() { throw new IOException('broken') }

            @Override
            int read(byte[] bytes, int offset, int length) { throw new IOException('broken') }
        }

        expect:
        XmlProbe.outcome { XmlProbe.reader().read(input, PART, { XMLStreamReader reader, int depth -> } as OfficePackageXml.Elements) } ==
                XmlProbe.rejection(OfficePackageRefusal.XML_UNREADABLE)
    }

    def "leaves the supplied stream open for its owner"() {
        given:
        boolean closed = false
        def input = new ByteArrayInputStream('<a/>'.bytes) {
            @Override
            void close() { closed = true }
        }

        when:
        XmlProbe.reader().read(input, PART, { XMLStreamReader reader, int depth -> } as OfficePackageXml.Elements)

        then:
        !closed
    }

    def "attribute returns the unqualified attribute value and refuses a missing or empty one with the given reason"() {
        given:
        String reported
        XmlProbe.reader().read(XmlProbe.stream('<a xmlns:p="urn:p" p:x="qualified" y="plain" z=""/>'), PART,
                { XMLStreamReader reader, int depth ->
                    reported = OfficePackageXml.attribute(reader, 'y', OfficePackageAbort.FORMAT)
                    for (name in ['x', 'z', 'absent']) {
                        try {
                            OfficePackageXml.attribute(reader, name, OfficePackageAbort.MEMBERS)
                            reported += ':accepted'
                        } catch (OfficePackageAbort stopped) {
                            reported += ':' + ((OfficePackageInspection.Rejected) stopped.result()).reason()
                        }
                    }
                } as OfficePackageXml.Elements)

        expect:
        reported == 'plain:MEMBERS:MEMBERS:MEMBERS'
    }

    def "the node budget is shared across successive documents read by one reader"() {
        given:
        def reader = XmlProbe.reader([nodes: 3])
        def callback = { XMLStreamReader element, int depth -> } as OfficePackageXml.Elements
        reader.read(XmlProbe.stream('<a><b/></a>'), PART, callback)

        when:
        reader.read(XmlProbe.stream('<a><b/></a>'), PART, callback)

        then:
        OfficePackageAbort stopped = thrown()
        stopped.result() == XmlProbe.rejection(OfficePackageRefusal.XML_STRUCTURE)
    }

    def "the parser rethrows the same complexity limit exception even when nested in IO exceptions"() {
        given:
        def exhausted = FileInspectionBudget.complexityExceeded()
        def input = new InputStream() {
            @Override
            int read() { throw new IOException(new IOException(exhausted)) }

            @Override
            int read(byte[] bytes, int offset, int length) { throw new IOException(new IOException(exhausted)) }
        }

        when:
        XmlProbe.reader().read(input, PART, { XMLStreamReader reader, int depth -> } as OfficePackageXml.Elements)

        then:
        FileInspectionBudget.Exceeded thrown = thrown()
        thrown.is(exhausted)
    }

    def "declares the PART, CONTENT_TYPES and RELATIONSHIPS forms in this order"() {
        expect:
        OfficePackageXml.Form.values().toList() == [PART, OfficePackageXml.Form.CONTENT_TYPES, OfficePackageXml.Form.RELATIONSHIPS]
    }

    def "the parser factory is configured to refuse DTDs, external entities and resources, and diagnostics"() {
        given:
        def factory = XmlProbe.reader().factory

        expect:
        verifyAll {
            factory.getProperty(javax.xml.stream.XMLInputFactory.IS_NAMESPACE_AWARE) == true
            factory.getProperty(javax.xml.stream.XMLInputFactory.IS_COALESCING) == false
            factory.getProperty(javax.xml.stream.XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES) == false
            factory.getProperty(javax.xml.stream.XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES) == false
            factory.getProperty(javax.xml.stream.XMLInputFactory.SUPPORT_DTD) == false
            factory.getProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD) == ''
            factory.getProperty('jdk.xml.maxElementDepth').toString() == (FileInspectionLimits.DEFAULT_OFFICE_XML_DEPTH + 1).toString()
        }
    }

    def "an external parameter entity is refused at its document type before any element is delivered"() {
        given:
        String xml = '<!DOCTYPE a [<!ENTITY % included SYSTEM "urn:fixture:external-entity"> %included;]><a/>'
        List<String> elements = []

        when:
        XmlProbe.reader().read(XmlProbe.stream(xml), PART, { XMLStreamReader reader, int depth ->
            elements << reader.localName
        } as OfficePackageXml.Elements)

        then:
        def refused = thrown(OfficePackageAbort.Refused)
        refused.result() == XmlProbe.rejection(OfficePackageRefusal.XML_DTD_FORBIDDEN)
        elements.isEmpty()
    }

    def "a parser diagnostic stops the parse instead of being reported"() {
        given:
        def factory = XmlProbe.reader().factory

        when:
        factory.getXMLReporter().report('message', 'error', null, null)

        then:
        thrown(javax.xml.stream.XMLStreamException)
    }

    def "an external DTD subset is refused before any resource is opened"() {
        given:
        def missing = directory.resolve('absent.dtd')

        expect:
        XmlProbe.outcome { visit("<!DOCTYPE a SYSTEM \"${missing.toUri()}\"><a/>") } == XmlProbe.rejection(OfficePackageRefusal.XML_DTD_FORBIDDEN)
        !java.nio.file.Files.exists(missing)
    }
}
