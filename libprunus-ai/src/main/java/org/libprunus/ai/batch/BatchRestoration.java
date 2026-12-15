package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public sealed interface BatchRestoration
        permits BatchRestoration.Lookup,
                BatchRestoration.Upload,
                BatchRestoration.Accepted,
                BatchRestoration.Read,
                BatchRestoration.Cleanup,
                BatchRestoration.Refused {

    record Lookup(OriginalBatchStage stage) implements BatchRestoration {
        public Lookup {
            require(stage, "stage", DEFAULT);
        }
    }

    record Upload(UploadedFile file) implements BatchRestoration {
        public Upload {
            require(file, "file", DEFAULT);
        }
    }

    record Accepted(AcceptedBatch batch) implements BatchRestoration {
        public Accepted {
            require(batch, "batch", DEFAULT);
        }
    }

    record Read(BatchRead request) implements BatchRestoration {
        public Read {
            require(request, "request", DEFAULT);
        }
    }

    record Cleanup(BatchObject object) implements BatchRestoration {
        public Cleanup {
            require(object, "cleanup object", DEFAULT);
        }
    }

    record Refused() implements BatchRestoration {}
}
