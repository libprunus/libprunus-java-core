package org.libprunus.file.fixture

import org.libprunus.file.OfficePackageInspection.Relationship
import org.libprunus.file.OfficePackageInspection.RelationshipOrigin
import org.libprunus.file.OfficePackageInspection.RelationshipTarget

final class CheckedPackage {
    static final URI MAIN_PART = new URI('/letters/main.xml')
    static final URI CORE_PART = new URI('/docProps/core.xml')
    static final URI FIRST_LINK = new URI('https://example.org/guide')
    static final URI SECOND_LINK = new URI('mailto:team@example.org')

    static Map<String, byte[]> parts() {
        def parts = OfficePackageFixtures.withMainBody(OfficePackageFixtures.wordParts(),
                '<body><hyperlink r:id="first"/><hyperlink r:id="second"/></body>')
        OfficePackageFixtures.withCoreProperties(parts, '<properties/>')
        OfficePackageFixtures.withMainRelationships(parts, [
                ['first', OfficePackageFixtures.HYPERLINK_TYPE, FIRST_LINK.toString(), 'External'],
                ['second', OfficePackageFixtures.HYPERLINK_TYPE, SECOND_LINK.toString(), 'External']])
        parts
    }

    static byte[] bytes() {
        OfficePackageFixtures.zip(parts())
    }

    static List<Relationship> rootRelationships() {
        [
            new Relationship(new RelationshipOrigin.Root(), 'opening', new URI(OfficePackageFixtures.OFFICE_DOCUMENT_TYPE),
                    new RelationshipTarget.Internal(MAIN_PART)),
            new Relationship(new RelationshipOrigin.Root(), 'metadata', new URI(OfficePackageFixtures.CORE_PROPERTIES_TYPE),
                    new RelationshipTarget.Internal(CORE_PART))
        ]
    }

    static List<Relationship> mainRelationships() {
        [
            new Relationship(new RelationshipOrigin.Part(MAIN_PART), 'first', new URI(OfficePackageFixtures.HYPERLINK_TYPE),
                    new RelationshipTarget.External(FIRST_LINK)),
            new Relationship(new RelationshipOrigin.Part(MAIN_PART), 'second', new URI(OfficePackageFixtures.HYPERLINK_TYPE),
                    new RelationshipTarget.External(SECOND_LINK))
        ]
    }
}
