package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.outcome.RedirectResponse;
import org.libprunus.ai.outcome.TransportEvidence;

public sealed interface BatchRetrieval
        permits BatchRetrieval.Page,
                BatchRetrieval.Ended,
                BatchRetrieval.BudgetExhausted,
                BatchRetrieval.Interrupted,
                BatchRetrieval.Unavailable,
                BatchRetrieval.Redirected {

    record Page(RetrievalPage page) implements BatchRetrieval {
        public Page {
            require(page, "retrieval page", DEFAULT);
        }
    }

    record Ended(RetrievalPage page) implements BatchRetrieval {
        public Ended {
            require(page, "retrieval page", DEFAULT);
        }
    }

    record BudgetExhausted(RetrievalPage page) implements BatchRetrieval {
        public BudgetExhausted {
            require(page, "retrieval page", DEFAULT);
        }
    }

    record Interrupted(RetrievalPage page, TransportEvidence evidence) implements BatchRetrieval {
        public Interrupted {
            require(page, "retrieval page", DEFAULT);
            require(evidence, "transport evidence", DEFAULT);
        }
    }

    record Unavailable() implements BatchRetrieval {}

    record Redirected(RedirectResponse response) implements BatchRetrieval {
        public Redirected {
            require(response, "redirect response", DEFAULT);
        }
    }
}
