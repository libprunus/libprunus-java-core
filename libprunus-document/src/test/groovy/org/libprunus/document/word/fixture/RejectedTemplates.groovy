package org.libprunus.document.word.fixture

import org.libprunus.document.word.WordLimits
import org.libprunus.document.word.WordRejection

final class RejectedTemplates {
    static final Set<WordRejection> NOT_REACHABLE_FROM_A_PLAIN_PACKAGE = [] as Set

    private RejectedTemplates() {}

    static final class Case {
        String label
        WordRejection rejection
        byte[] bytes
        WordLimits limits
    }

    static final class Accepted {
        String label
        int namePlacedAtParagraph = 1
        byte[] bytes
        WordLimits limits
    }

    static byte[] document() {
        WordTemplateBuilder.template().paragraph('Notes {{name}}').build()
    }

    static List<Case> rejected() {
        byte[] document = document()
        byte[] stored = WordRejectionFixtures.stored(document)
        [
            new Case(label: 'one byte over the template limit', rejection: WordRejection.TOO_LARGE, bytes: document,
                    limits: WordLimitsBuilder.limits(maximumTemplateBytes: document.length - 1)),
            new Case(label: 'plain bytes', rejection: WordRejection.NOT_A_WORD_DOCUMENT,
                    bytes: WordRejectionFixtures.plainText(), limits: WordLimitsBuilder.limits()),
            new Case(label: 'a zip holding a text file', rejection: WordRejection.NOT_A_WORD_DOCUMENT,
                    bytes: WordRejectionFixtures.zipOfTextFile(), limits: WordLimitsBuilder.limits()),
            new Case(label: 'a spreadsheet package', rejection: WordRejection.NOT_A_WORD_DOCUMENT,
                    bytes: WordRejectionFixtures.spreadsheet(), limits: WordLimitsBuilder.limits()),
            new Case(label: 'a password protected document', rejection: WordRejection.ENCRYPTED,
                    bytes: WordRejectionFixtures.passwordProtected(document, 'sample-secret'),
                    limits: WordLimitsBuilder.limits()),
            new Case(label: 'one byte over the unpacked limit', rejection: WordRejection.UNPACKED_TOO_LARGE,
                    bytes: stored,
                    limits: WordLimitsBuilder.limits(maximumExpandedBytes: WordRejectionFixtures.expandedBytes(stored) - 1)),
            new Case(label: 'one level deeper than the element depth limit', rejection: WordRejection.TOO_COMPLEX,
                    bytes: DeepTemplates.reachingElementDepth(DeepTemplates.ELEMENT_DEPTH_LIMIT + 1, 'Notes {{name}}'),
                    limits: WordLimitsBuilder.limits()),
            new Case(label: 'one package entry over the entry limit', rejection: WordRejection.TOO_MANY_PACKAGE_ENTRIES, bytes: document,
                    limits: WordLimitsBuilder.limits(maximumPackageEntries: WordRejectionFixtures.partCount(document) - 1))
        ]
    }

    static List<Accepted> acceptedAtTheLimit() {
        byte[] document = document()
        byte[] stored = WordRejectionFixtures.stored(document)
        [
            new Accepted(label: 'template bytes', bytes: document,
                    limits: WordLimitsBuilder.limits(maximumTemplateBytes: document.length)),
            new Accepted(label: 'unpacked bytes', bytes: stored,
                    limits: WordLimitsBuilder.limits(maximumExpandedBytes: WordRejectionFixtures.expandedBytes(stored))),
            new Accepted(label: 'element depth', bytes: DeepTemplates.reachingElementDepth(DeepTemplates.ELEMENT_DEPTH_LIMIT, '{{name}}'),
                    namePlacedAtParagraph: 2, limits: WordLimitsBuilder.limits()),
            new Accepted(label: 'package entries', bytes: document,
                    limits: WordLimitsBuilder.limits(maximumPackageEntries: WordRejectionFixtures.partCount(document)))
        ]
    }
}
