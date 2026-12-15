package org.libprunus.buildguard.rule;

import java.util.Optional;
import org.libprunus.buildguard.source.SourcePosition;
import org.libprunus.buildguard.source.Symbol;

/**
 * A structured finding reported by a static check.
 *
 * @param ruleId the identifier of the rule that reported the finding
 * @param severity the finding's severity
 * @param symbol the symbol associated with the finding
 * @param occurrenceKind the kind of occurrence reported
 * @param position the source position, if available
 * @param message the finding's diagnostic message
 */
public record Finding(
        String ruleId,
        StaticCheckSeverity severity,
        Symbol symbol,
        OccurrenceKind occurrenceKind,
        Optional<SourcePosition> position,
        String message) {}
