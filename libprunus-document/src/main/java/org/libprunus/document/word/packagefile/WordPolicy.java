package org.libprunus.document.word.packagefile;

import java.util.List;
import java.util.Objects;
import org.libprunus.document.word.inspection.ExternalRelationships;
import org.libprunus.file.OfficeOpc;

public record WordPolicy(ExternalRelationships allowedAdditionalTypes, java.util.function.Predicate<String> allows) {
    public WordPolicy(ExternalRelationships allowedAdditionalTypes) {
        this(
                allowedAdditionalTypes,
                type -> isHyperlink(type) || allowedAdditionalTypes.types().contains(type));
    }

    public static final WordPolicy DEFAULT = new WordPolicy(new ExternalRelationships(List.of()));

    public static boolean isHyperlink(String type) {
        return OfficeOpc.isRelationshipType(type, "hyperlink");
    }

    public WordPolicy {
        Objects.requireNonNull(allowedAdditionalTypes);
        Objects.requireNonNull(allows);
    }
}
