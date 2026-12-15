package org.libprunus.buildguard.source;

import java.util.Set;

public record DeclarationOrigins(Set<Symbol> implicitMembers, Set<Symbol> recordAccessors) {
    public static final FactKey<DeclarationOrigins> FACT =
            new FactKey<>(InputKind.CLASS_FILES, "class-index", "declaration-origins/v1", DeclarationOrigins.class);
}
