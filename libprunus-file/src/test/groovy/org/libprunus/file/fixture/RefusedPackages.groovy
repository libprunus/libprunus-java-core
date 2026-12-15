package org.libprunus.file.fixture

import java.nio.file.Path
import org.libprunus.file.OfficeFileDetector
import org.libprunus.file.OfficePackageRefusal
import org.libprunus.file.OfficePackageRequest

final class RefusedPackages {
    private static final int TINY_MEMBER_LIMIT = 2
    private static final int TINY_XML_DEPTH = 2

    enum Variant {
        NOT_A_PACKAGE(OfficePackageRefusal.FORMAT),
        PASSWORD_PROTECTED(OfficePackageRefusal.ENCRYPTED),
        EXPANDED_BEYOND_BOUND(OfficePackageRefusal.EXPANDED_BYTES),
        MORE_MEMBERS_THAN_BOUND(OfficePackageRefusal.MEMBERS),
        XML_DEEPER_THAN_BOUND(OfficePackageRefusal.XML_STRUCTURE),
        MALFORMED_PROPERTIES_XML(OfficePackageRefusal.XML_UNREADABLE),
        DOCUMENT_TYPE_DECLARATION(OfficePackageRefusal.XML_DTD_FORBIDDEN),
        CASE_ALIASED_MEMBER(OfficePackageRefusal.AMBIGUOUS_MEMBER),
        UNREADABLE_RELATIONSHIP_PART(OfficePackageRefusal.RELATIONSHIPS_UNREADABLE),
        MISSING_INTERNAL_TARGET(OfficePackageRefusal.RELATIONSHIPS_UNREADABLE),
        DANGLING_RELATIONSHIP_ID(OfficePackageRefusal.RELATIONSHIPS_UNREADABLE),
        LOCAL_HEADER_NAME_MISMATCH(OfficePackageRefusal.INCONSISTENT_ENTRY),
        CYCLIC_ALLOCATION_CHAIN(OfficePackageRefusal.TOO_COMPLEX)

        final OfficePackageRefusal refusal

        Variant(OfficePackageRefusal refusal) {
            this.refusal = refusal
        }
    }

    static byte[] bytes(Variant variant) {
        def parts = OfficePackageFixtures.wordParts()
        switch (variant) {
            case Variant.NOT_A_PACKAGE:
                return OfficePackageFixtures.utf8('plain text, not an archive')
            case Variant.PASSWORD_PROTECTED:
                return OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD)
            case Variant.EXPANDED_BEYOND_BOUND:
                return OfficePackageFixtures.zip(parts)
            case Variant.MORE_MEMBERS_THAN_BOUND:
                return OfficePackageFixtures.zip(parts)
            case Variant.XML_DEEPER_THAN_BOUND:
                return OfficePackageFixtures.zip(OfficePackageFixtures.withCoreProperties(parts,
                        '<properties><a><b><c/></b></a></properties>'))
            case Variant.MALFORMED_PROPERTIES_XML:
                return OfficePackageFixtures.zip(OfficePackageFixtures.withCoreProperties(parts,
                        '<properties><unclosed></properties>'))
            case Variant.DOCUMENT_TYPE_DECLARATION:
                return OfficePackageFixtures.zip(OfficePackageFixtures.withCoreProperties(parts,
                        '<!DOCTYPE properties [<!ENTITY owner "x">]><properties>&owner;</properties>'))
            case Variant.CASE_ALIASED_MEMBER:
                parts['letters/Main.xml'] = parts[OfficePackageFixtures.MAIN_PART]
                return OfficePackageFixtures.zip(parts)
            case Variant.UNREADABLE_RELATIONSHIP_PART:
                parts['_rels/.rels'] = OfficePackageFixtures.utf8('<Relationships><Relationship Id="opening"')
                return OfficePackageFixtures.zip(parts)
            case Variant.MISSING_INTERNAL_TARGET:
                return OfficePackageFixtures.zip(OfficePackageFixtures.withRootRelationship(parts,
                        'orphan', OfficePackageFixtures.HYPERLINK_TYPE, 'letters/absent.xml'))
            case Variant.DANGLING_RELATIONSHIP_ID:
                return OfficePackageFixtures.zip(OfficePackageFixtures.withMainBody(parts,
                        '<body><hyperlink r:id="nobody"/></body>'))
            case Variant.LOCAL_HEADER_NAME_MISMATCH:
                return OfficePackageFixtures.withMismatchedLocalName(OfficePackageFixtures.zip(parts))
            case Variant.CYCLIC_ALLOCATION_CHAIN:
                byte[] compound = OfficeFileFixtures.compound()
                OfficeFileFixtures.putLittleEndianInt(compound, 512 + 3 * Integer.BYTES, 3)
                return compound
        }
    }

    static OfficePackageRequest request(Variant variant, Path input) {
        def builder = new OfficePackageRequestBuilder()
                .detector(new OfficeFileDetector(OfficeFileDetector.Kind.WORD))
                .input(input)
        switch (variant) {
            case Variant.EXPANDED_BEYOND_BOUND:
                builder.maximumExpandedBytes(1L)
                break
            case Variant.MORE_MEMBERS_THAN_BOUND:
                builder.limits(new FileInspectionLimitsBuilder().maximumMembers(TINY_MEMBER_LIMIT).build())
                break
            case Variant.XML_DEEPER_THAN_BOUND:
                builder.maximumXmlDepth(TINY_XML_DEPTH)
                break
            default:
                break
        }
        builder.build()
    }
}
