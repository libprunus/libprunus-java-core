package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.Set;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

@NotApi
public enum ReceptionRefusal {
    STATUS(ObservationProblem.RESPONSE_INVALID, RefusalRule.RANGE, "http response status"),
    CONTENT_CODING(ObservationProblem.RESPONSE_INVALID, RefusalRule.INVALID_INPUT, "response content coding"),
    HEADER_COUNT(ObservationProblem.RECEIVE_LIMIT, RefusalRule.LIMIT_EXCEEDED, "header count"),
    PARSER(ObservationProblem.RECEIVE_LIMIT, RefusalRule.LIMIT_EXCEEDED, "response parser");

    private final ObservationProblem problem;
    private final RefusalRule rule;
    private final String subject;

    ReceptionRefusal(ObservationProblem problem, RefusalRule rule, String subject) {
        this.problem = problem;
        this.rule = rule;
        this.subject = subject;
    }

    public void recordIn(Set<ObservationProblem> evidence) {
        if (evidence.add(problem)) {
            OUTCOME.logRefusal(rule, subject);
        }
    }
}
