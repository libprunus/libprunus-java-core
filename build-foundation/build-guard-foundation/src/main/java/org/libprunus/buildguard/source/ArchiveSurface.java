package org.libprunus.buildguard.source;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.buildguard.source.ResolvedReferences.Target;
import org.libprunus.buildguard.source.ResolvedReferences.Variant;

public record ArchiveSurface(
        Set<Symbol> expected, Map<Symbol, Entry> indexed, Map<Variant, Map<String, Target>> resolvedTypes) {
    public static final FactKey<ArchiveSurface> FACT =
            new FactKey<>(InputKind.ARCHIVE, "archive-index", "final-publication-entries/v1", ArchiveSurface.class);

    public ArchiveSurface {
        expected = Set.copyOf(expected);
        indexed = Map.copyOf(indexed);
        var byVariant = new java.util.HashMap<Variant, Map<String, Target>>();
        resolvedTypes.forEach((variant, types) -> byVariant.put(variant, Map.copyOf(types)));
        resolvedTypes = Map.copyOf(byVariant);
    }

    public enum Channel {
        CLASS,
        RESOURCE,
        SERVICE,
        SPRING_IMPORTS,
        POM,
        VARIANT_METADATA,
        RUNTIME_COMPONENT
    }

    public record Entry(
            Variant variant,
            String path,
            Channel channel,
            Set<String> sources,
            Set<String> objectReferences,
            List<ResolvedReferences.Edge> classReferences,
            List<String> descriptorLines) {
        public Entry {
            sources = Set.copyOf(sources);
            objectReferences = Set.copyOf(objectReferences);
            classReferences = List.copyOf(classReferences);
            descriptorLines = List.copyOf(descriptorLines);
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private @Nullable Variant variant;
            private @Nullable String path;
            private @Nullable Channel channel;
            private @Nullable Set<String> sources;
            private @Nullable Set<String> objectReferences;
            private List<ResolvedReferences.Edge> classReferences = List.of();
            private List<String> descriptorLines = List.of();

            private Builder() {}

            public Builder variant(Variant variant) {
                this.variant = variant;
                return this;
            }

            public Builder path(String path) {
                this.path = path;
                return this;
            }

            public Builder channel(Channel channel) {
                this.channel = channel;
                return this;
            }

            public Builder sources(Set<String> sources) {
                this.sources = sources;
                return this;
            }

            public Builder objectReferences(Set<String> objectReferences) {
                this.objectReferences = objectReferences;
                return this;
            }

            public Builder classReferences(List<ResolvedReferences.Edge> classReferences) {
                this.classReferences = classReferences;
                return this;
            }

            public Builder descriptorLines(List<String> descriptorLines) {
                this.descriptorLines = descriptorLines;
                return this;
            }

            public Entry build() {
                return new Entry(
                        Objects.requireNonNull(variant),
                        Objects.requireNonNull(path),
                        Objects.requireNonNull(channel),
                        Objects.requireNonNull(sources),
                        Objects.requireNonNull(objectReferences),
                        classReferences,
                        descriptorLines);
            }
        }
    }

    public boolean complete() {
        return !expected.isEmpty()
                && expected.size() == indexed.size()
                && expected.equals(indexed.keySet())
                && indexed.values().stream().anyMatch(entry -> entry.variant().production());
    }
}
