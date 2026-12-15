package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public sealed interface BatchAcceptedObject permits BatchAcceptedObject.File, BatchAcceptedObject.Container {

    record File(UploadedFile file) implements BatchAcceptedObject {
        public File {
            require(file, "file", DEFAULT);
        }
    }

    record Container(AcceptedBatch batch) implements BatchAcceptedObject {
        public Container {
            require(batch, "batch", DEFAULT);
        }
    }
}
