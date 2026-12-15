package org.libprunus.ai.construction.fixture

import static org.libprunus.ai.construction.ConstructionBounds.IdentifierAlphabet.UNRESTRICTED
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE

import java.time.Duration
import org.libprunus.ai.construction.ConstructionBounds

final class ConstructionBoundsTestData {
    static ConstructionBounds unrestrictedIdentifiers(int length = PROFILE.identifierLength()) {
        ConstructionBounds.builder().identifierLength(length).identifierAlphabet(UNRESTRICTED).build()
    }

    static ConstructionBounds withDisplayNameLength(int length) {
        ConstructionBounds.builder().displayNameLength(length).build()
    }

    static ConstructionBounds withExclusiveEvidenceBytes(int bytes) {
        ConstructionBounds.builder().exclusiveEvidenceBytes(bytes).build()
    }

    static ConstructionBounds withHeaderFieldBytes(int bytes) {
        ConstructionBounds.builder().headerFieldBytes(bytes).build()
    }

    static ConstructionBounds withIdentifierLength(int length) {
        ConstructionBounds.builder().identifierLength(length).build()
    }

    static ConstructionBounds withInstructionAndDisplayLengths(int instructionLength, int displayLength) {
        ConstructionBounds.builder().instructionVersionLength(instructionLength).displayNameLength(displayLength).build()
    }

    static ConstructionBounds withInstructionVersionLength(int length) {
        ConstructionBounds.builder().instructionVersionLength(length).build()
    }

    static ConstructionBounds withItems(int items) {
        ConstructionBounds.builder().items(items).build()
    }

    static ConstructionBounds withItemsAndIdentifierLength(int items, int identifierLength) {
        ConstructionBounds.builder().items(items).identifierLength(identifierLength).build()
    }

    static ConstructionBounds withManifestUtf8Bytes(int bytes) {
        ConstructionBounds.builder().manifestUtf8Bytes(bytes).build()
    }

    static ConstructionBounds withPartitionBytes(int bytes) {
        ConstructionBounds.builder().partitionBytes(bytes).build()
    }

    static ConstructionBounds withProxyHostLength(int length) {
        ConstructionBounds.builder().proxyHostLength(length).build()
    }

    static ConstructionBounds withPublicationCloseTimeout(Duration timeout) {
        ConstructionBounds.builder().publicationCloseTimeout(timeout).build()
    }

    static ConstructionBounds withRegionLength(int length) {
        ConstructionBounds.builder().regionLength(length).build()
    }

    static ConstructionBounds withSlotCandidates(int candidates) {
        ConstructionBounds.builder().slotCandidates(candidates).build()
    }

    static ConstructionBounds withSlotCandidatesAndExclusiveLimits(int candidates, int limits) {
        ConstructionBounds.builder().slotCandidates(candidates).exclusiveLimits(limits).build()
    }

    static ConstructionBounds withUsageLexemeLength(int length) {
        ConstructionBounds.builder().usageLexemeLength(length).build()
    }
}
