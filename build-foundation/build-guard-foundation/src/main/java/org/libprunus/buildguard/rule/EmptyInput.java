package org.libprunus.buildguard.rule;

import org.libprunus.buildguard.source.InputKind;

/**
 * A condition under which an input partition may be empty.
 *
 * @param input the input kind
 * @param partitionKey the affected partition
 * @param conditionId the condition that permits an empty partition
 */
public record EmptyInput(InputKind input, String partitionKey, String conditionId) {}
