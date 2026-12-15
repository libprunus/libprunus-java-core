package org.libprunus.buildguard.source;

import java.util.Optional;

public interface SymbolIndex {

    Optional<Symbol> resolve(SymbolKind kind, String canonicalKey);
}
