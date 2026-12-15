package org.libprunus.buildguard.rule;

import java.util.Optional;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.InputView;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.SymbolIndex;
import org.libprunus.buildguard.source.TypeHierarchy;
import org.libprunus.buildguard.table.ProjectTables;

public record CheckContext(
        String module,
        InputKind input,
        Optional<SourceSetRole> sourceSet,
        Optional<TypeHierarchy> typeHierarchy,
        InputView model,
        ProjectTables tables,
        SymbolIndex symbols) {}
