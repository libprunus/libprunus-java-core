package org.libprunus.file;

import java.net.URI;
import java.util.List;

public sealed interface OfficePackageInspection {
    enum SaveMode {
        EDITABLE,
        ENCODED_INTERNAL_TARGET
    }

    enum Namespace {
        TRANSITIONAL,
        STRICT
    }

    enum Exposure {
        EXTERNAL_LINK("external_link"),
        EXTERNAL_IMAGE("external_image"),
        DDE("dde"),
        EMBEDDED_OLE("embedded_ole");

        public final String wire;

        Exposure(String wire) {
            this.wire = wire;
        }
    }

    record Checked(
            List<Relationship> relationships,
            long expandedBytes,
            SaveMode saveMode,
            Namespace namespace,
            List<Exposure> exposures,
            boolean vbaProject)
            implements OfficePackageInspection {
        public Checked {
            relationships = List.copyOf(relationships);
            exposures = List.copyOf(exposures);
        }
    }

    record Rejected(OfficePackageRefusal reason) implements OfficePackageInspection {}

    record Cancelled() implements OfficePackageInspection {}

    record Relationship(RelationshipOrigin origin, String id, URI type, RelationshipTarget target) {}

    sealed interface RelationshipOrigin {
        record Root() implements RelationshipOrigin {}

        record Part(URI part) implements RelationshipOrigin {}
    }

    sealed interface RelationshipTarget {
        record Internal(URI target) implements RelationshipTarget {}

        record External(URI target) implements RelationshipTarget {}
    }
}
