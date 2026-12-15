package org.libprunus.file

import java.nio.charset.StandardCharsets
final class XmlProbe {
    static OfficePackageXml reader(Map options = [:]) {
        int depth = options.depth != null ? (int) options.depth : FileInspectionLimits.DEFAULT_OFFICE_XML_DEPTH
        OptionalLong nodes = options.nodes != null ? OptionalLong.of((long) options.nodes) : OptionalLong.empty()
        Closure cancelled = options.cancelled ?: { false }
        Runnable checkpoint = {
            if (cancelled.call()) throw new OfficePackageAbort.Cancelled()
        } as Runnable
        new OfficePackageXml(checkpoint, depth, nodes)
    }

    static OfficePackageInspection outcome(Closure body) {
        try {
            body.call()
            null
        } catch (OfficePackageAbort stopped) {
            stopped.result()
        }
    }

    static OfficePackageInspection.Rejected rejection(OfficePackageRefusal reason) {
        new OfficePackageInspection.Rejected(reason)
    }

    static InputStream stream(String xml) {
        new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))
    }
}
