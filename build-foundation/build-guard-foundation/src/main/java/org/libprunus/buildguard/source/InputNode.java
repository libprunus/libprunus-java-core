package org.libprunus.buildguard.source;

import java.util.Optional;

public interface InputNode {

    String kind();

    Optional<Symbol> enclosingSymbol();

    Optional<SourcePosition> position();
}
