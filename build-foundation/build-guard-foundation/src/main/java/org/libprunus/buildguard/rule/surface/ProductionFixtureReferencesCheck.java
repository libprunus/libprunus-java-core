package org.libprunus.buildguard.rule.surface;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.libprunus.buildguard.rule.FindingSink;
import org.libprunus.buildguard.rule.ManagedCheck;
import org.libprunus.buildguard.rule.SettlementContext;
import org.libprunus.buildguard.source.ArchiveSurface;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.ResolvedReferences;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.Symbol;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.source.TaskRole;

@NullMarked
public final class ProductionFixtureReferencesCheck extends ManagedCheck {
    public ProductionFixtureReferencesCheck() {
        super(
                "production-fixture-references",
                declaration(
                        InputKind.ARCHIVE,
                        ALL_VARIANTS,
                        Set.of(),
                        Set.of(ResolvedReferences.CLASSES, ArchiveSurface.FACT),
                        Set.of(TaskRole.COMPILE, TaskRole.PACKAGE, TaskRole.DEPENDENCY_RESOLUTION),
                        Set.of(SymbolKind.TYPE, SymbolKind.MEMBER, SymbolKind.ARCHIVE_ENTRY)));
    }

    @Override
    public void finish(SettlementContext context, FindingSink sink) {
        var surface = context.fact(ArchiveSurface.FACT);
        if (!surface.complete()) {
            throw new IllegalStateException("Incomplete publication inventory");
        }
        for (var edge : context.fact(ResolvedReferences.CLASSES).edges()) {
            if (edge.source().production()) {
                check(edge.site(), edge.target(), sink);
            }
        }
        surface.indexed().forEach((symbol, entry) -> {
            if (!entry.variant().production()) {
                return;
            }
            for (var edge : entry.classReferences()) {
                if (!entry.variant().equals(edge.source())) {
                    throw new IllegalStateException("Class reference belongs to a different publication variant");
                }
                check(edge.site(), edge.target(), sink);
            }
            switch (entry.channel()) {
                case SERVICE, SPRING_IMPORTS -> {
                    var types = Objects.requireNonNull(
                            surface.resolvedTypes().get(entry.variant()),
                            "Missing descriptor resolution for published variant");
                    if (entry.channel() == ArchiveSurface.Channel.SERVICE) {
                        String prefix = "META-INF/services/";
                        if (!entry.path().startsWith(prefix)) {
                            throw new IllegalStateException("Invalid service descriptor path");
                        }
                        descriptor(symbol, entry.path().substring(prefix.length()), types, sink);
                    }
                    for (int index = 0; index < entry.descriptorLines().size(); index++) {
                        String line = entry.descriptorLines().get(index);
                        int comment = line.indexOf('#');
                        String name = (comment < 0 ? line : line.substring(0, comment)).strip();
                        if (!name.isEmpty()) {
                            descriptor(
                                    new Symbol(symbol.kind(), symbol.canonicalKey() + ":" + (index + 1)),
                                    name,
                                    types,
                                    sink);
                        }
                    }
                }
                case CLASS, RESOURCE, POM, VARIANT_METADATA, RUNTIME_COMPONENT -> {}
            }
        });
    }

    private void descriptor(Symbol site, String name, Map<String, ResolvedReferences.Target> types, FindingSink sink) {
        check(site, Objects.requireNonNull(types.get(name), "Unresolved descriptor type"), sink);
    }

    private void check(Symbol site, ResolvedReferences.Target target, FindingSink sink) {
        if (target.variant().role() == SourceSetRole.TEST_FIXTURES) {
            reject(
                    sink,
                    site,
                    "fixture-target",
                    "Production reference to a fixture declaration: "
                            + target.declaration().canonicalKey());
        }
    }
}
