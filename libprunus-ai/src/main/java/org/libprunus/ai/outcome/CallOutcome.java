package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.ConstructionBounds.OUTCOME_ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;

public sealed interface CallOutcome
        permits CallOutcome.Answered,
                CallOutcome.ToolCalls,
                CallOutcome.Refused,
                CallOutcome.TurnedAway,
                CallOutcome.Uncertain,
                CallOutcome.Redirected,
                CallOutcome.NotStarted,
                CallOutcome.StoppedBeforeHandoff {
    record Answered(ExecutedAnswer answer, Observation evidence) implements CallOutcome {
        public Answered {
            BuilderLifecycle.require(answer, "answer", OUTCOME);
            BuilderLifecycle.require(evidence, "evidence", OUTCOME);
        }

        @Override
        public String toString() {
            return "Answered";
        }
    }

    final class ToolCalls implements CallOutcome {

        private final List<ToolChoice> choices;
        private final Observation evidence;

        ToolCalls(List<ToolChoice> choices, Observation evidence) {
            this(choices, evidence, PROFILE);
        }

        ToolCalls(List<ToolChoice> choices, Observation evidence, ConstructionBounds bounds) {
            requireBounds(bounds);
            BuilderLifecycle.require(choices, "tool choices", OUTCOME, PLURAL);
            BuilderLifecycle.require(evidence, "evidence", OUTCOME);
            requireItemCount(choices.size(), "tool choice count", bounds.items(), OUTCOME_ITEM_COUNT);
            choices = OUTCOME.copyOf(choices, "tool choices");
            BuilderLifecycle.require(
                    !choices.isEmpty(), "tool choice count", OUTCOME, "At least one tool choice is required");
            this.choices = choices;
            this.evidence = evidence;
        }

        public List<ToolChoice> choices() {
            return choices;
        }

        public Observation evidence() {
            return evidence;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof ToolCalls value && choices.equals(value.choices) && evidence.equals(value.evidence);
        }

        @Override
        public int hashCode() {
            return 31 * choices.hashCode() + evidence.hashCode();
        }

        @Override
        public String toString() {
            return "ToolCalls[choices=" + choices + ", evidence=" + evidence + "]";
        }
    }

    record Refused(RefusalReason reason, Observation evidence) implements CallOutcome {
        public Refused {
            BuilderLifecycle.require(reason, "reason", OUTCOME);
            BuilderLifecycle.require(evidence, "evidence", OUTCOME);
        }
    }

    record TurnedAway(RetryAfter delay, Observation evidence) implements CallOutcome {
        public TurnedAway {
            BuilderLifecycle.require(delay, "delay", OUTCOME);
            BuilderLifecycle.require(evidence, "evidence", OUTCOME);
            var reported = evidence.transport().retryAfter();
            if (reported.isPresent() && reported.get() != RetryAfterKind.from(delay)) {
                throw OUTCOME.invalid(
                        RefusalRule.CONSISTENCY,
                        "retry-after evidence",
                        "Retry-After kind differs from the transport evidence");
            }
        }
    }

    record Uncertain(Observation evidence) implements CallOutcome {
        public Uncertain {
            BuilderLifecycle.require(evidence, "evidence", OUTCOME);
        }
    }

    record Redirected(RedirectResponse response) implements CallOutcome {
        public Redirected {
            BuilderLifecycle.require(response, "redirect response", OUTCOME);
        }
    }

    record NotStarted() implements CallOutcome {}

    record StoppedBeforeHandoff(HandoffStopReason reason) implements CallOutcome {
        public StoppedBeforeHandoff {
            BuilderLifecycle.require(reason, "reason", OUTCOME);
        }
    }
}
