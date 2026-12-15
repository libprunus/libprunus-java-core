package org.libprunus.document.word.packagefile;

import java.util.LinkedHashSet;
import java.util.List;
import org.libprunus.document.word.inspection.ExternalRelationships;
import org.libprunus.file.OfficePackageInspection;

final class WordRelationships {
    private WordRelationships() {}

    static ExternalRelationships externalTypes(OfficePackageInspection.Checked checked) {
        var types = new LinkedHashSet<String>();
        for (var relationship : checked.relationships()) {
            if (relationship.target() instanceof OfficePackageInspection.RelationshipTarget.External) {
                types.add(relationship.type().toString());
            }
        }
        return new ExternalRelationships(List.copyOf(types));
    }

    static boolean allowed(ExternalRelationships found, ExternalRelationships additional) {
        for (String type : found.types()) {
            if (!WordPolicy.isHyperlink(type) && !additional.types().contains(type)) {
                return false;
            }
        }
        return true;
    }
}
