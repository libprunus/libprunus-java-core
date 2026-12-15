package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.Optional;
import org.libprunus.ai.construction.BuilderLifecycle;

public record AnswerCitation(
        AnswerContentIdentity content,
        Optional<ReportedCitationOffsets> reportedOffsets,
        SearchCitation citation,
        SearchSource.Text citedText) {

    public AnswerCitation(
            AnswerContentIdentity content, Optional<ReportedCitationOffsets> reportedOffsets, SearchCitation citation) {
        this(content, reportedOffsets, citation, new SearchSource.Absent());
    }

    public AnswerCitation {
        BuilderLifecycle.require(content, "answer content identity", OUTCOME);
        BuilderLifecycle.require(reportedOffsets, "reported citation offsets state", OUTCOME);
        BuilderLifecycle.require(citation, "citation", OUTCOME);
        BuilderLifecycle.require(citedText, "cited text state", OUTCOME);
    }
}
