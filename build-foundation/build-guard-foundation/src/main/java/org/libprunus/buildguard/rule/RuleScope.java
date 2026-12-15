package org.libprunus.buildguard.rule;

import java.util.Set;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.table.ModuleRole;

/**
 * The roles and origins to which a rule applies.
 *
 * @param moduleRoles applicable module roles
 * @param sourceSets applicable source set roles
 * @param origins applicable input origins
 */
public record RuleScope(Set<ModuleRole> moduleRoles, Set<SourceSetRole> sourceSets, Set<Origin> origins) {}
