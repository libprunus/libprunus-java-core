package org.libprunus.buildguard.rule;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.InputNode;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.Symbol;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.source.TaskRole;
import org.libprunus.buildguard.table.ModuleRole;
import org.libprunus.buildguard.table.TableKind;
import org.libprunus.buildguard.table.TableRequirement;
import org.libprunus.buildguard.table.TableRole;

public abstract class ManagedCheck implements IndexedStaticCheck {
    protected static final RuleScope PRODUCTION = new RuleScope(
            Set.of(
                    ModuleRole.JAVA_LIBRARY,
                    ModuleRole.JAVA_APPLICATION,
                    ModuleRole.CORE_PLUGIN,
                    ModuleRole.BUILD_LOGIC,
                    ModuleRole.DATA,
                    ModuleRole.CONTRACT,
                    ModuleRole.TOOL),
            Set.of(SourceSetRole.MAIN, SourceSetRole.GENERATED),
            Set.of(Origin.PRODUCTION, Origin.GENERATED));
    protected static final RuleScope ALL_VARIANTS =
            new RuleScope(PRODUCTION.moduleRoles(), Set.of(SourceSetRole.values()), Set.of(Origin.values()));
    protected static final TableRequirement RULE_DATA =
            new TableRequirement(TableRole.RULE_DATA, TableKind.RULE_DATA, 1);

    private final String rule;
    private final CheckDeclaration declaration;

    protected ManagedCheck(String rule, CheckDeclaration declaration) {
        this.rule = rule;
        this.declaration = declaration;
    }

    protected static CheckDeclaration declaration(
            InputKind settlement,
            RuleScope scope,
            Set<TableRequirement> tables,
            Set<FactKey<?>> facts,
            Set<TaskRole> tasks,
            Set<SymbolKind> symbols) {
        var inputs = facts.stream().map(FactKey::input).collect(Collectors.toSet());
        inputs.add(settlement);
        return new CheckDeclaration(
                Set.copyOf(inputs),
                settlement,
                scope,
                symbols,
                tasks,
                tables,
                Map.of(),
                Set.of(),
                facts,
                Set.of(),
                Set.of());
    }

    @Override
    public final String id() {
        return rule;
    }

    @Override
    public final CheckDeclaration declaration() {
        return declaration;
    }

    @Override
    public final void inspect(InputNode node, CheckContext context, FindingSink sink) {
        if (!declaration.inputs().contains(context.input())) {
            throw new IllegalArgumentException("Input outside declaration for " + id());
        }
    }

    protected final void reject(FindingSink sink, Symbol symbol, String occurrence, String diagnostic) {
        sink.report(new Finding(
                id(), StaticCheckSeverity.ERROR, symbol, new OccurrenceKind(occurrence), Optional.empty(), diagnostic));
    }

    protected static Symbol module(SettlementContext context) {
        return new Symbol(SymbolKind.MODULE, context.input().module());
    }
}
