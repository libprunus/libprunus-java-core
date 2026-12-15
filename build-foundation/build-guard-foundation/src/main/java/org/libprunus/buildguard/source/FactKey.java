package org.libprunus.buildguard.source;

/**
 * A typed key for a fact produced from an input.
 *
 * @param <T> the fact value type
 * @param input the input kind that supplies the fact
 * @param producerId the fact producer identifier
 * @param schemaId the fact schema identifier
 * @param valueType the class of the fact value
 */
public record FactKey<T>(InputKind input, String producerId, String schemaId, Class<T> valueType) {}
