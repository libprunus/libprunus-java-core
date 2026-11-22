package org.libprunus.file.fixture

import org.libprunus.file.FileInspectionLimits

final class FileInspectionLimitsBuilder {

    private long maximumExpandedBytes = 1_000_000
    private int maximumMembers = 1000
    private int maximumDepth = 8
    private int jsonMaximumDepth = 500
    private int jsonMaximumNumberLength = 1000
    private int jsonMaximumStringLength = 100_000_000
    private int jsonMaximumNameLength = 50000

    FileInspectionLimitsBuilder maximumExpandedBytes(long maximumExpandedBytes) {
        this.maximumExpandedBytes = maximumExpandedBytes
        this
    }

    FileInspectionLimitsBuilder maximumMembers(int maximumMembers) {
        this.maximumMembers = maximumMembers
        this
    }

    FileInspectionLimitsBuilder maximumDepth(int maximumDepth) {
        this.maximumDepth = maximumDepth
        this
    }

    FileInspectionLimitsBuilder jsonMaximumDepth(int jsonMaximumDepth) {
        this.jsonMaximumDepth = jsonMaximumDepth
        this
    }

    FileInspectionLimitsBuilder jsonMaximumNumberLength(int jsonMaximumNumberLength) {
        this.jsonMaximumNumberLength = jsonMaximumNumberLength
        this
    }

    FileInspectionLimitsBuilder jsonMaximumStringLength(int jsonMaximumStringLength) {
        this.jsonMaximumStringLength = jsonMaximumStringLength
        this
    }

    FileInspectionLimitsBuilder jsonMaximumNameLength(int jsonMaximumNameLength) {
        this.jsonMaximumNameLength = jsonMaximumNameLength
        this
    }

    FileInspectionLimits build() {
        FileInspectionLimits.builder()
                .maximumExpandedBytes(maximumExpandedBytes)
                .maximumMembers(maximumMembers)
                .maximumDepth(maximumDepth)
                .jsonMaximumDepth(jsonMaximumDepth)
                .jsonMaximumNumberLength(jsonMaximumNumberLength)
                .jsonMaximumStringLength(jsonMaximumStringLength)
                .jsonMaximumNameLength(jsonMaximumNameLength)
                .build()
    }
}
