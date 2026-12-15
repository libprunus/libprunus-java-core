package org.libprunus.buildguard.rule.surface;

import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.libprunus.buildguard.rule.FindingSink;
import org.libprunus.buildguard.rule.ManagedCheck;
import org.libprunus.buildguard.rule.SettlementContext;
import org.libprunus.buildguard.source.ArchiveSurface;
import org.libprunus.buildguard.source.DevelopmentObjects;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.source.TaskRole;

@NullMarked
public final class ReleaseArtifactDataCheck extends ManagedCheck {
    private record Sources(Set<String> seedSources) {
        private Sources {
            seedSources = Set.copyOf(seedSources);
        }

        boolean development(String source, DevelopmentObjects objects, SourceSetRole role) {
            var origin =
                    Objects.requireNonNull(objects.sourceOrigins().get(source), "Missing publication source origin");
            return seedSources.contains(source)
                    || origin == Origin.TEST
                    || (origin == Origin.FIXTURE && role != SourceSetRole.TEST_FIXTURES);
        }
    }

    public ReleaseArtifactDataCheck() {
        super(
                "release-artifact-data",
                declaration(
                        InputKind.ARCHIVE,
                        ALL_VARIANTS,
                        Set.of(RULE_DATA),
                        Set.of(ArchiveSurface.FACT, DevelopmentObjects.FACT),
                        Set.of(TaskRole.PACKAGE, TaskRole.PUBLICATION),
                        Set.of(SymbolKind.ARCHIVE_ENTRY)));
    }

    @Override
    public void finish(SettlementContext context, FindingSink sink) {
        var surface = context.fact(ArchiveSurface.FACT);
        if (!surface.complete()) {
            throw new IllegalStateException("Incomplete publication inventory");
        }
        var objects = context.fact(DevelopmentObjects.FACT);
        var sources = context.input().tables().require(RULE_DATA.role(), Sources.class);
        surface.indexed().forEach((symbol, entry) -> {
            var role = entry.variant().role();
            if (!entry.variant().production() && role != SourceSetRole.TEST_FIXTURES) {
                return;
            }
            if (entry.sources().isEmpty()) {
                throw new IllegalStateException("Missing publication entry provenance");
            }
            for (var source : entry.sources()) {
                if (sources.development(source, objects, role)) {
                    reject(sink, symbol, "development-source", "Published entry contains development data.");
                }
            }
            for (var reference : entry.objectReferences()) {
                var definitions = Objects.requireNonNull(
                        objects.definingSources().get(reference),
                        "Missing defining sources for a publication reference");
                if (definitions.stream().allMatch(source -> sources.development(source, objects, role))) {
                    reject(sink, symbol, "development-object", "Published entry references a development-only object.");
                }
            }
        });
    }
}
