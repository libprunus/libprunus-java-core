package org.libprunus.file;

import org.libprunus.core.annotation.NotApi;

public enum OfficePackageRefusal {
    FORMAT,
    ENCRYPTED,
    EXPANDED_BYTES,
    MEMBERS,
    XML_STRUCTURE,
    XML_UNREADABLE,
    XML_DTD_FORBIDDEN,
    AMBIGUOUS_MEMBER,
    RELATIONSHIPS_UNREADABLE,
    INCONSISTENT_ENTRY,
    TOO_COMPLEX;

    @NotApi
    public FileInspectionResult inspectionResult() {
        return switch (this) {
            case ENCRYPTED -> FileInspectionResult.ENCRYPTED;
            case MEMBERS -> FileInspectionResult.TOO_MANY_MEMBERS;
            case XML_STRUCTURE, TOO_COMPLEX -> FileInspectionResult.TOO_COMPLEX;
            case FORMAT,
                    EXPANDED_BYTES,
                    XML_UNREADABLE,
                    XML_DTD_FORBIDDEN,
                    AMBIGUOUS_MEMBER,
                    RELATIONSHIPS_UNREADABLE,
                    INCONSISTENT_ENTRY -> FileInspectionResult.MISMATCH;
        };
    }
}
