package org.libprunus.file.fixture

import java.nio.file.Path
import org.libprunus.file.FileContentInspection
import org.libprunus.file.FileInspectionLimits
import org.libprunus.file.FileInspectionResult
import org.libprunus.file.OfficeFileDetector
import org.libprunus.file.OfficePackageInspection

enum OfficeInspectionEntryPoint {
    DETECTOR, PACKAGE_REQUEST

    String inspect(Path file, FileInspectionLimits limits) {
        return switch (this) {
            case DETECTOR -> detect(file, limits).name()
            case PACKAGE_REQUEST -> OfficePackageRequestBuilder.verdict(request(file, limits))
        }
    }

    static FileInspectionResult detect(Path file, FileInspectionLimits limits) {
        FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, limits.newBudget(limits.maximumExpandedBytes()))
    }

    static OfficePackageInspection request(Path file, FileInspectionLimits limits) {
        FileContentInspection.inspectOfficePackage(new OfficePackageRequestBuilder().input(file).limits(limits).build())
    }
}
