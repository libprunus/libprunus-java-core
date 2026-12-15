package org.libprunus.document.word.inspection.fixture

import org.libprunus.document.word.fixture.MalformedParts
import org.libprunus.document.word.fixture.SpreadsheetFixture
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.inspection.WordRejection

final class RejectedTemplates {
    static final Set<WordRejection> WRITE_POLICY_ONLY = [WordRejection.EXTERNAL_RELATIONSHIP_NOT_ALLOWED] as Set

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
                    bytes: SpreadsheetFixture.workbook(), limits: WordLimitsBuilder.limits()),
            new Case(label: 'a password protected document', rejection: WordRejection.ENCRYPTED,
                    bytes: WordRejectionFixtures.passwordProtected(document, 'sample-secret'),
                    limits: WordLimitsBuilder.limits()),
            new Case(label: 'one byte over the unpacked limit', rejection: WordRejection.UNPACKED_TOO_LARGE,
                    bytes: stored,
                    limits: WordLimitsBuilder.limits(maximumExpandedBytes: WordRejectionFixtures.expandedBytes(stored) - 1)),
            new Case(label: 'one level deeper than the depth the document parser accepts', rejection: WordRejection.TOO_COMPLEX,
                    bytes: DeepTemplates.reachingElementDepth(DeepTemplates.PARSER_DEPTH_CEILING + 1, 'Notes {{name}}'),
                    limits: WordLimitsBuilder.limits()),
            new Case(label: 'nested at the file module default depth', rejection: WordRejection.TOO_COMPLEX,
                    bytes: DeepTemplates.reachingElementDepth(DeepTemplates.FILE_DEFAULT_ELEMENT_DEPTH, 'Notes {{name}}'),
                    limits: WordLimitsBuilder.limits()),
            new Case(label: 'one package entry over the entry limit', rejection: WordRejection.TOO_MANY_PACKAGE_ENTRIES, bytes: document,
                    limits: WordLimitsBuilder.limits(maximumPackageEntries: WordRejectionFixtures.partCount(document) - 1)),
            new Case(label: 'unreadable relationships', rejection: WordRejection.RELATIONSHIPS_UNREADABLE,
                    bytes: MalformedParts.replacing(document, '_rels/.rels', '<Relationships><Relationship'),
                    limits: WordLimitsBuilder.limits()),
            new Case(label: 'document type declaration', rejection: WordRejection.XML_DTD_FORBIDDEN,
                    bytes: MalformedParts.replacing(document, 'docProps/core.xml', '<!DOCTYPE properties><properties/>'),
                    limits: WordLimitsBuilder.limits()),
            new Case(label: 'case-aliased main part', rejection: WordRejection.AMBIGUOUS_PACKAGE_MEMBER,
                    bytes: WordRejectionFixtures.withAliasedMainPart(document), limits: WordLimitsBuilder.limits()),
            new Case(label: 'inconsistent local entry', rejection: WordRejection.INCONSISTENT_PACKAGE_ENTRY,
                    bytes: WordRejectionFixtures.withMismatchedLocalName(stored), limits: WordLimitsBuilder.limits())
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
            new Accepted(label: 'document parser depth minus one', bytes: DeepTemplates.reachingElementDepth(DeepTemplates.PARSER_DEPTH_CEILING - 1, '{{name}}'),
                    namePlacedAtParagraph: 2, limits: WordLimitsBuilder.limits()),
            new Accepted(label: 'package entries', bytes: document,
                    limits: WordLimitsBuilder.limits(maximumPackageEntries: WordRejectionFixtures.partCount(document)))
        ]
    }
}
