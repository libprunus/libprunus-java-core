package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.Optional;
import org.libprunus.ai.construction.BuilderLifecycle;

public record SearchCitation(
        ReportedUrl.Value url, Optional<CitationTitle> title, boolean destinationAllowed, Optional<CitationSpan> span) {

    public SearchCitation {
        BuilderLifecycle.require(url, "citation url", OUTCOME);
        BuilderLifecycle.require(title, "citation title state", OUTCOME);
        BuilderLifecycle.require(span, "citation span state", OUTCOME);
    }
}
