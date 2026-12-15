package org.libprunus.buildguard.rule.finitevalue;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.libprunus.buildguard.rule.CheckContext;
import org.libprunus.buildguard.rule.CheckDeclaration;
import org.libprunus.buildguard.rule.Finding;
import org.libprunus.buildguard.rule.FindingSink;
import org.libprunus.buildguard.rule.IndexedStaticCheck;
import org.libprunus.buildguard.rule.OccurrenceKind;
import org.libprunus.buildguard.rule.RuleScope;
import org.libprunus.buildguard.rule.SettlementContext;
import org.libprunus.buildguard.rule.StaticCheckSeverity;
import org.libprunus.buildguard.source.CompilerFacts;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.InputNode;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.SourcePosition;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.Symbol;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.source.TaskRole;
import org.libprunus.buildguard.table.ModuleRole;

public final class ClosedBranchCheck implements IndexedStaticCheck {
    public static final String ID = "closed-branch";
    private static final String ENUM_RESULT = org.libprunus.buildguard.javasource.NativeEnumCases.ID;
    private static final CheckDeclaration DECLARATION = new CheckDeclaration(
            Set.of(InputKind.JAVA_SOURCE, InputKind.TEXT_BUILD),
            InputKind.TEXT_BUILD,
            new RuleScope(
                    Set.copyOf(EnumSet.complementOf(EnumSet.of(ModuleRole.FRONTEND))),
                    Set.copyOf(EnumSet.allOf(SourceSetRole.class)),
                    Set.of(Origin.PRODUCTION, Origin.FIXTURE, Origin.TEST, Origin.BUILD)),
            Set.of(SymbolKind.TYPE, SymbolKind.MEMBER),
            Set.of(TaskRole.COMPILE, TaskRole.GROOVY_COMPILE),
            Set.of(),
            Map.of(
                    InputKind.JAVA_SOURCE,
                    Set.of(CompilerFacts.JAVA.producerId()),
                    InputKind.TEXT_BUILD,
                    Set.of(CompilerFacts.GROOVY.producerId())),
            Set.of(),
            Set.of(CompilerFacts.JAVA, CompilerFacts.GROOVY),
            Set.of(ENUM_RESULT),
            Set.of());

    @Override
    public String id() {
        return ID;
    }

    @Override
    public CheckDeclaration declaration() {
        return DECLARATION;
    }

    @Override
    public void inspect(InputNode node, CheckContext context, FindingSink sink) {
        // Java and Groovy dispatches belong to different partitions and are joined only at settlement.
    }

    @Override
    public void finish(SettlementContext context, FindingSink sink) {
        context.result(ENUM_RESULT);
        var compiled = List.of(context.fact(CompilerFacts.JAVA), context.fact(CompilerFacts.GROOVY));
        for (int index = 0; index < compiled.size(); index++) {
            var partition = compiled.get(index);
            for (var dispatch : partition.dispatches()) {
                if (index == 1
                        && !dispatch.handled().containsAll(dispatch.type().branches())) {
                    var missing = new java.util.TreeSet<>(dispatch.type().branches());
                    missing.removeAll(dispatch.handled());
                    report(
                            sink,
                            dispatch.type().type(),
                            "missing-groovy-branches",
                            Optional.of(dispatch.position()),
                            "Missing Groovy branches " + missing);
                }
                if (dispatch.hasDefault()) {
                    report(
                            sink,
                            dispatch.type().type(),
                            "absorbing-default",
                            Optional.of(dispatch.position()),
                            "Closed dispatch has a default");
                }
            }
        }
    }

    private static void report(
            FindingSink sink, String type, String kind, Optional<SourcePosition> position, String message) {
        sink.report(new Finding(
                ID,
                StaticCheckSeverity.ERROR,
                new Symbol(SymbolKind.TYPE, type),
                new OccurrenceKind(kind),
                position,
                message));
    }
}
