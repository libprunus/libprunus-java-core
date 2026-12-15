package org.libprunus.document.word.packagefile;

import java.io.IOException;
import java.util.Optional;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.openxml4j.opc.ContentTypes;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.internal.PackagePropertiesPart;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.xmlbeans.XmlException;

public final class WordPackage {
    private WordPackage() {}

    public static Optional<XWPFDocument> open(OPCPackage wordPackage) throws IOException {
        try {
            XWPFDocument document = new XWPFDocument(wordPackage);
            // POI reads the extended and custom properties only here, and saving fails late on a core part it
            // could not parse, which it keeps as a plain part after logging.
            document.getProperties();
            return holdsUnreadableCoreProperties(wordPackage) ? Optional.empty() : Optional.of(document);
        } catch (POIXMLException unreadable) {
            return Optional.empty();
        } catch (IllegalArgumentException failure) {
            return unreadableXml(failure);
        }
    }

    private static boolean holdsUnreadableCoreProperties(OPCPackage wordPackage) {
        for (PackagePart part : wordPackage.getPartsByContentType(ContentTypes.CORE_PROPERTIES_PART)) {
            if (!(part instanceof PackagePropertiesPart)) {
                return true;
            }
        }
        return false;
    }

    private static Optional<XWPFDocument> unreadableXml(IllegalArgumentException failure) {
        if (failure.getCause() instanceof XmlException) {
            return Optional.empty();
        }
        throw failure;
    }
}
