package org.libprunus.buildguard.classfile;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.ResolvedComponent;

public record SelectedArtifactOrigins(List<CompileClasspath> classpaths) {
    public static final FactKey<SelectedArtifactOrigins> KEY = new FactKey<>(
            InputKind.CLASS_FILES,
            "selected-artifact-origins",
            "selected-artifact-origins/v1",
            SelectedArtifactOrigins.class);

    public record Capability(String group, String name, String version) {}

    public record Variant(Map<String, String> attributes, List<Capability> capabilities) {
        public Variant {
            attributes = Map.copyOf(attributes);
            capabilities = List.copyOf(capabilities);
        }
    }

    public record Selection<T extends ResolvedComponent>(
            T component, Variant variant, String artifact, String fingerprint, Set<String> classEntries) {
        public Selection {
            classEntries = Set.copyOf(classEntries);
        }
    }

    public record CompileClasspath(
            String partition,
            ResolvedComponent.Project consumer,
            List<Selection<ResolvedComponent.Project>> projects,
            List<Selection<ResolvedComponent.Module>> modules) {
        public CompileClasspath {
            projects = List.copyOf(projects);
            modules = List.copyOf(modules);
        }
    }

    public SelectedArtifactOrigins {
        classpaths = List.copyOf(classpaths);
        if (classpaths.isEmpty()
                || classpaths.stream()
                                .map(CompileClasspath::partition)
                                .distinct()
                                .count()
                        != classpaths.size()) {
            throw new IllegalArgumentException("Missing or duplicate selected compile classpath");
        }
    }
}
