package org.libprunus.buildguard.source;

/**
 * The identity of a symbol.
 *
 * @param kind the symbol kind
 * @param canonicalKey the canonical identifier within the kind
 */
public record Symbol(SymbolKind kind, String canonicalKey) {}
