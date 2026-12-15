package org.libprunus.buildguard.rule.surface.fixture

import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.rule.CheckContext
import org.libprunus.buildguard.rule.RuleExecution
import org.libprunus.buildguard.rule.RuleResult
import org.libprunus.buildguard.source.InputView
import org.libprunus.buildguard.source.PartitionFacts
import org.libprunus.buildguard.source.SourceSetRole
import org.libprunus.buildguard.source.SymbolIndex
import org.libprunus.buildguard.table.ProjectTables
import org.libprunus.buildguard.table.TableRole
import org.libprunus.buildguard.wiring.ModuleRuleBindings

class GuardSettlement {
    static List findings(String id, Map facts, Map data) {
        def tables = [require: { role, type ->
            assert role == TableRole.RULE_DATA
            GuardReportJson.decode(data, type)
        }] as ProjectTables
        findings(id, facts, tables)
    }

    static List findings(String id, Map facts, ProjectTables tables, Map<String, RuleResult> upstream = [:]) {
        def rule = new ModuleRuleBindings([id], GuardSettlement.classLoader).selected().get(id)
        def partitions = rule.declaration().inputs().collectEntries { kind ->
            def capabilities = facts.keySet().findAll { it.input() == kind }.collectMany { [it.producerId(), it.schemaId()] }.toSet()
            def model = [kind: { kind }, capabilities: { capabilities }, nodes: { [] }] as InputView
            [(kind): [new PartitionFacts.Partition(kind, 'main'), new CheckContext(':sample', kind,
                Optional.of(SourceSetRole.MAIN), Optional.empty(), model, tables, { k, key -> Optional.empty() } as SymbolIndex)]]
        }
        def indexed = facts.collectEntries { key, value ->
            def partition = partitions[key.input()][0]
            [(key): new PartitionFacts(key, Set.of(partition), [(partition): value], { it.first() })]
        }
        def contexts = partitions.values().collectEntries { [(it[0]): it[1]] }
        def inputs = new RuleExecution.Inputs(':sample', contexts, indexed, rule.declaration().requiredTables(), upstream.keySet(), upstream)
        def binding = new RuleExecution.Binding(rule, contexts.keySet(), partitions[rule.declaration().settlementInput()][0])
        def results = RuleExecution.settle(inputs, [binding])
        assert results*.ruleId() == [id]
        results.first().findings()
    }
}
