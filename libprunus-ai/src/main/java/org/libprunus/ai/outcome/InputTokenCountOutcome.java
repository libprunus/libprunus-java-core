package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.json.JsonNumber;

/** The result of one input-token count; transport evidence is read on the enclosing result. */
public sealed interface InputTokenCountOutcome
        permits InputTokenCountOutcome.Unsupported,
                InputTokenCountOutcome.NotStarted,
                InputTokenCountOutcome.StoppedBeforeHandoff,
                InputTokenCountOutcome.Redirected,
                InputTokenCountOutcome.Reply {

    record Unsupported() implements InputTokenCountOutcome {}

    record NotStarted() implements InputTokenCountOutcome {}

    record StoppedBeforeHandoff(HandoffStopReason reason) implements InputTokenCountOutcome {
        public StoppedBeforeHandoff {
            BuilderLifecycle.require(reason, "stop reason", OUTCOME);
        }
    }

    record Redirected(RedirectResponse response) implements InputTokenCountOutcome {
        public Redirected {
            BuilderLifecycle.require(response, "redirect response", OUTCOME);
        }
    }

    /** The outcomes an adapter reader may decide from a verified original reception. */
    sealed interface Reply extends InputTokenCountOutcome
            permits InputTokenCountOutcome.Counted,
                    InputTokenCountOutcome.Refused,
                    InputTokenCountOutcome.TurnedAway,
                    InputTokenCountOutcome.Uncertain {}

    /** Carries the proven integer with its original numeral. */
    record Counted(JsonNumber inputTokens) implements Reply {
        public Counted {
            BuilderLifecycle.require(inputTokens, "input tokens", OUTCOME);
        }
    }

    record Refused(RefusalReason reason) implements Reply {
        public Refused {
            BuilderLifecycle.require(reason, "refusal reason", OUTCOME);
        }
    }

    record TurnedAway(RetryAfter delay) implements Reply {
        public TurnedAway {
            BuilderLifecycle.require(delay, "retry delay", OUTCOME);
        }
    }

    record Uncertain() implements Reply {}
}
