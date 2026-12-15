package org.libprunus.file.fixture

import org.libprunus.file.FileInspectionLimits

final class FileInspectionLimitsBuilder {

    private long maximumExpandedBytes = 1_000_000
    private int maximumMembers = 1000
    private int maximumDepth = 8
    private Integer maximumOfficeXmlDepth
    private Integer maximumOfficeRelationshipsPerSource
    private Integer maximumOfficeRelationshipsPerPackage
    private Integer maximumOfficeContentTypeEntries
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

    FileInspectionLimitsBuilder maximumOfficeXmlDepth(int maximumOfficeXmlDepth) {
        this.maximumOfficeXmlDepth = maximumOfficeXmlDepth
        this
    }

    FileInspectionLimitsBuilder maximumOfficeRelationshipsPerSource(int limit) {
        maximumOfficeRelationshipsPerSource = limit
        this
    }

    FileInspectionLimitsBuilder maximumOfficeRelationshipsPerPackage(int limit) {
        maximumOfficeRelationshipsPerPackage = limit
        this
    }

    FileInspectionLimitsBuilder maximumOfficeContentTypeEntries(int limit) {
        maximumOfficeContentTypeEntries = limit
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
        def builder = FileInspectionLimits.builder()
                .maximumExpandedBytes(maximumExpandedBytes)
                .maximumMembers(maximumMembers)
                .maximumDepth(maximumDepth)
                .jsonMaximumDepth(jsonMaximumDepth)
                .jsonMaximumNumberLength(jsonMaximumNumberLength)
                .jsonMaximumStringLength(jsonMaximumStringLength)
                .jsonMaximumNameLength(jsonMaximumNameLength)
        if (maximumOfficeXmlDepth != null) builder.maximumOfficeXmlDepth(maximumOfficeXmlDepth)
        if (maximumOfficeRelationshipsPerSource != null) builder.maximumOfficeRelationshipsPerSource(maximumOfficeRelationshipsPerSource)
        if (maximumOfficeRelationshipsPerPackage != null) builder.maximumOfficeRelationshipsPerPackage(maximumOfficeRelationshipsPerPackage)
        if (maximumOfficeContentTypeEntries != null) builder.maximumOfficeContentTypeEntries(maximumOfficeContentTypeEntries)
        builder.build()
    }
}
