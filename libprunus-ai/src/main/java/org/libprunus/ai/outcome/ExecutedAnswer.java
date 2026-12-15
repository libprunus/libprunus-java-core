package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import org.libprunus.ai.construction.BuilderLifecycle;

public sealed interface ExecutedAnswer
        permits ExecutedAnswer.Candidate, ExecutedAnswer.Refusal, ExecutedAnswer.Invalid {

    record Candidate(Answer value) implements ExecutedAnswer {
        public Candidate {
            BuilderLifecycle.require(value, "candidate answer", OUTCOME);
        }

        @Override
        public String toString() {
            return "Candidate";
        }
    }

    record Refusal(ExecutedRefusal reason) implements ExecutedAnswer {
        public Refusal {
            BuilderLifecycle.require(reason, "executed refusal reason", OUTCOME);
        }
    }

    record Invalid(OutputProblem problem) implements ExecutedAnswer {
        public Invalid {
            BuilderLifecycle.require(problem, "output problem", OUTCOME);
        }
    }
}
