package org.libprunus.buildguard.source;

import java.util.List;
import org.gradle.api.artifacts.result.ResolvedVariantResult;

public record ResolvedReferences(List<Edge> edges) {
    public static final FactKey<ResolvedReferences> CLASSES = new FactKey<>(
            InputKind.CLASS_FILES, "class-index", "resolved-class-references/v1", ResolvedReferences.class);

    public ResolvedReferences {
        edges = List.copyOf(edges);
    }

    public record Variant(ResolvedComponent component, String identity, SourceSetRole role) {
        public static Variant from(ResolvedVariantResult variant, String identity, SourceSetRole role) {
            return new Variant(ResolvedComponent.from(variant.getOwner()), identity, role);
        }

        public boolean production() {
            return switch (role) {
                case MAIN, GENERATED -> true;
                case TEST, TEST_FIXTURES, INTEGRATION_TEST, BUILD_SUPPORT -> false;
            };
        }
    }

    public record Target(Variant variant, Symbol type, Symbol declaration) {}

    public record Edge(Variant source, Symbol site, Target target) {}
}
