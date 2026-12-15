@SuppressWarnings("requires-automatic")
module org.libprunus.document {
    requires static transitive org.jspecify;
    requires apache.mime4j.core;
    requires java.xml;
    requires org.apache.commons.compress;
    requires org.apache.commons.io;
    requires org.apache.poi.ooxml;
    requires org.apache.poi.ooxml.schemas;
    requires org.apache.poi.poi;
    requires org.apache.poi.scratchpad;
    requires org.apache.pdfbox;
    requires org.apache.xmlbeans;
    requires org.commonmark;
    requires org.commonmark.ext.autolink;
    requires org.commonmark.ext.footnotes;
    requires org.commonmark.ext.gfm.strikethrough;
    requires org.commonmark.ext.gfm.tables;
    requires org.commonmark.ext.task.list.items;
    requires org.libprunus.core;
    requires org.libprunus.crypto;
    requires org.libprunus.crypto.zip;
    requires transitive org.libprunus.document.rendering;
    requires transitive org.libprunus.file;
    requires transitive org.libprunus.json;
    requires org.nibor.autolink;

    exports org.libprunus.document;
    exports org.libprunus.document.archive;
    exports org.libprunus.document.link;
    exports org.libprunus.document.mail;
    exports org.libprunus.document.preparation;
    exports org.libprunus.document.spreadsheet;
    exports org.libprunus.document.template;
    exports org.libprunus.document.text.output;
    exports org.libprunus.document.text;
    exports org.libprunus.document.word.inspection;
    exports org.libprunus.document.word.markdown;
    exports org.libprunus.document.word.structure;
    exports org.libprunus.document.word.template;
    exports org.libprunus.document.word.value;
    exports org.libprunus.document.word;
}
