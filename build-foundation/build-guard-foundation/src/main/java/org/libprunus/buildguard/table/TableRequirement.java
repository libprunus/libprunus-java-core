package org.libprunus.buildguard.table;

/**
 * A table required by a rule.
 *
 * @param role the role under which the table is bound
 * @param kind the expected table kind
 * @param schemaVersion the required schema version
 */
public record TableRequirement(TableRole role, TableKind kind, int schemaVersion) {}
