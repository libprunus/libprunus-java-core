package org.libprunus.file.fixture

import java.nio.file.Files
import java.nio.file.Path
import java.util.function.BooleanSupplier
import org.libprunus.file.FileContentInspection
import org.libprunus.file.FileInspectionLimits
import org.libprunus.file.OfficeFileDetector
import org.libprunus.file.OfficePackageInspection
import org.libprunus.file.OfficePackageRefusal
import org.libprunus.file.OfficePackageRequest

final class OfficePackageRequestBuilder {
    private OfficeFileDetector detector = new OfficeFileDetector(OfficeFileDetector.Kind.WORD)
    private Path input
    private FileInspectionLimits limits = new FileInspectionLimitsBuilder().build()
    private Long maximumExpandedBytes
    private Integer maximumXmlDepth
    private Long maximumXmlNodes
    private BooleanSupplier cancelled = { false } as BooleanSupplier

    static OfficePackageInspection inspect(Path directory, byte[] bytes, Map options = [:]) {
        Path file = Files.write(Files.createTempFile(directory, 'probe', '.docx'), bytes)
        def builder = new OfficePackageRequestBuilder().input(file)
        if (options.kind) builder.detector(new OfficeFileDetector(options.kind))
        if (options.limits != null) builder.limits(options.limits)
        if (options.members != null) {
            builder.limits(new FileInspectionLimitsBuilder().maximumMembers((int) options.members).build())
        }
        if (options.expanded != null) builder.maximumExpandedBytes((Long) options.expanded)
        if (options.depth != null) builder.maximumXmlDepth((int) options.depth)
        if (options.nodes != null) builder.maximumXmlNodes((long) options.nodes)
        if (options.cancelled != null) builder.cancelled(options.cancelled as BooleanSupplier)
        FileContentInspection.inspectOfficePackage(builder.build())
    }

    static OfficePackageInspection.Rejected rejected(OfficePackageRefusal reason) {
        new OfficePackageInspection.Rejected(reason)
    }

    static String verdict(OfficePackageInspection inspection) {
        switch (inspection) {
            case OfficePackageInspection.Checked: return 'CHECKED'
            case OfficePackageInspection.Cancelled: return 'CANCELLED'
            case OfficePackageInspection.Rejected: return inspection.reason().name()
        }
    }

    OfficePackageRequestBuilder detector(OfficeFileDetector detector) {
        this.detector = detector
        this
    }

    OfficePackageRequestBuilder input(Path input) {
        this.input = input
        this
    }

    OfficePackageRequestBuilder limits(FileInspectionLimits limits) {
        this.limits = limits
        this
    }

    OfficePackageRequestBuilder maximumExpandedBytes(Long maximumExpandedBytes) {
        this.maximumExpandedBytes = maximumExpandedBytes
        this
    }

    OfficePackageRequestBuilder maximumXmlDepth(int maximumXmlDepth) {
        this.maximumXmlDepth = maximumXmlDepth
        this
    }

    OfficePackageRequestBuilder maximumXmlNodes(long maximumXmlNodes) {
        this.maximumXmlNodes = maximumXmlNodes
        this
    }

    OfficePackageRequestBuilder cancelled(BooleanSupplier cancelled) {
        this.cancelled = cancelled
        this
    }

    OfficePackageRequest build() {
        def builder = OfficePackageRequest.builder()
                .detector(detector)
                .input(input)
                .limits(limits)
                .cancelled(cancelled)
        if (maximumExpandedBytes != null) builder.maximumExpandedBytes(maximumExpandedBytes)
        if (maximumXmlDepth != null) builder.maximumXmlDepth(maximumXmlDepth)
        if (maximumXmlNodes != null) builder.maximumXmlNodes(maximumXmlNodes)
        builder.build()
    }
}
