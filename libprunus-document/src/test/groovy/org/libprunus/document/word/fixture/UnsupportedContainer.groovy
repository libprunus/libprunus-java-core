package org.libprunus.document.word.fixture

enum UnsupportedContainer {
    TEXT_BOX('txbxContent', true) {
        String xml(String text) {
            '<w:r><w:pict><v:shape xmlns:v="urn:schemas-microsoft-com:vml"><v:textbox><w:txbxContent><w:p><w:r><w:t>' +
                    text + '</w:t></w:r></w:p></w:txbxContent></v:textbox></v:shape></w:pict></w:r>'
        }
    },
    INSERTION('<w:ins ', true) {
        String xml(String text) {
            '<w:ins w:id="1" w:author="Sample Editor" w:date="2021-02-03T04:05:06Z"><w:r><w:t>' + text + '</w:t></w:r></w:ins>'
        }
    },
    DELETION('<w:del ', true) {
        String xml(String text) {
            '<w:del w:id="1" w:author="Sample Editor" w:date="2021-02-03T04:05:06Z"><w:r><w:delText>' + text + '</w:delText></w:r></w:del>'
        }
    },
    SMART_TAG('smartTag', true) {
        String xml(String text) {
            '<w:smartTag w:uri="urn:example:section" w:element="place"><w:r><w:t>' + text + '</w:t></w:r></w:smartTag>'
        }
    },
    INSTRUCTION_TEXT('instrText', true) {
        String xml(String text) {
            '<w:r><w:instrText xml:space="preserve">' + text + '</w:instrText></w:r>'
        }
    },
    CUSTOM_XML('customXml', true) {
        String xml(String text) {
            '<w:customXml w:element="section"><w:r><w:t>' + text + '</w:t></w:r></w:customXml>'
        }
    },
    FIELD_SIMPLE('fldSimple', true) {
        String xml(String text) {
            '<w:fldSimple w:instr="PAGE"><w:r><w:t>' + text + '</w:t></w:r></w:fldSimple>'
        }
    },
    MOVE_TO('<w:moveTo ', true) {
        String xml(String text) {
            '<w:moveTo w:id="1" w:author="Sample Editor" w:date="2021-02-03T04:05:06Z"><w:r><w:t>' + text + '</w:t></w:r></w:moveTo>'
        }
    },
    DIRECTION('<w:dir ', true) {
        String xml(String text) {
            '<w:dir w:val="ltr"><w:r><w:t>' + text + '</w:t></w:r></w:dir>'
        }
    },
    BIDI_OVERRIDE('<w:bdo ', true) {
        String xml(String text) {
            '<w:bdo w:val="rtl"><w:r><w:t>' + text + '</w:t></w:r></w:bdo>'
        }
    },
    CONTROL_IN_HYPERLINK('<w:hyperlink', true) {
        String xml(String text) {
            '<w:hyperlink w:anchor="section"><w:sdt><w:sdtContent><w:r><w:t>' + text + '</w:t></w:r></w:sdtContent></w:sdt></w:hyperlink>'
        }
    }

    final String marker
    final boolean marksText

    UnsupportedContainer(String marker, boolean marksText) {
        this.marker = marker
        this.marksText = marksText
    }

    abstract String xml(String text)

    static List<UnsupportedContainer> holdingMarkers() {
        values().findAll { it.marksText }
    }

    static List<UnsupportedContainer> barriers() {
        [CUSTOM_XML, DIRECTION, BIDI_OVERRIDE]
    }
}
