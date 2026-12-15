package org.libprunus.file.fixture

import org.libprunus.file.FileInspectionBudget

final class FileInspectionBudgetBuilder {

    private final FileInspectionLimitsBuilder limits = new FileInspectionLimitsBuilder()

    FileInspectionBudgetBuilder maximumExpandedBytes(long maximumExpandedBytes) {
        limits.maximumExpandedBytes(maximumExpandedBytes)
        this
    }

    FileInspectionBudgetBuilder maximumMembers(int maximumMembers) {
        limits.maximumMembers(maximumMembers)
        this
    }

    FileInspectionBudgetBuilder maximumDepth(int maximumDepth) {
        limits.maximumDepth(maximumDepth)
        this
    }

    FileInspectionBudgetBuilder maximumOfficeXmlDepth(int maximumOfficeXmlDepth) {
        limits.maximumOfficeXmlDepth(maximumOfficeXmlDepth)
        this
    }

    FileInspectionBudgetBuilder jsonMaximumDepth(int jsonMaximumDepth) {
        limits.jsonMaximumDepth(jsonMaximumDepth)
        this
    }

    FileInspectionBudgetBuilder jsonMaximumNumberLength(int jsonMaximumNumberLength) {
        limits.jsonMaximumNumberLength(jsonMaximumNumberLength)
        this
    }

    FileInspectionBudgetBuilder jsonMaximumStringLength(int jsonMaximumStringLength) {
        limits.jsonMaximumStringLength(jsonMaximumStringLength)
        this
    }

    FileInspectionBudgetBuilder jsonMaximumNameLength(int jsonMaximumNameLength) {
        limits.jsonMaximumNameLength(jsonMaximumNameLength)
        this
    }

    FileInspectionBudget build() {
        def built = limits.build()
        built.newBudget(built.maximumExpandedBytes())
    }
}
