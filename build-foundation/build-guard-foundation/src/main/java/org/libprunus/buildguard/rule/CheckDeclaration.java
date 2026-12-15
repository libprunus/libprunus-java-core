package org.libprunus.buildguard.rule;

import java.util.Map;
import java.util.Set;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.source.TaskRole;
import org.libprunus.buildguard.table.TableRequirement;

/**
 * The inputs, scope, and dependencies of a static check.
 *
 * @param inputs the input kinds consumed by the check
 * @param settlementInput the input kind on which the check finishes
 * @param scope the roles and origins to which the check applies
 * @param symbolKinds the symbol kinds used by the check
 * @param taskRoles the task roles used by the check
 * @param requiredTables the tables the check requires
 * @param requiredCapabilities the required capabilities by input kind
 * @param allowedEmptyInputs the input partitions and conditions that permit empty input
 * @param requiredFacts the fact keys the check may read
 * @param requiredRuleResults the upstream rule identifiers whose results the check may read
 * @param exceptionIds the declared exception identifiers
 */
public record CheckDeclaration(
        Set<InputKind> inputs,
        InputKind settlementInput,
        RuleScope scope,
        Set<SymbolKind> symbolKinds,
        Set<TaskRole> taskRoles,
        Set<TableRequirement> requiredTables,
        Map<InputKind, Set<String>> requiredCapabilities,
        Set<EmptyInput> allowedEmptyInputs,
        Set<FactKey<?>> requiredFacts,
        Set<String> requiredRuleResults,
        Set<String> exceptionIds) {}
