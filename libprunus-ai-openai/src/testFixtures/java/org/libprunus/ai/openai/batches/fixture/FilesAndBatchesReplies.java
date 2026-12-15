package org.libprunus.ai.openai.batches.fixture;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.client.fixture.PeerReply;
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;

public final class FilesAndBatchesReplies {
    private FilesAndBatchesReplies() {}

    public static PeerReply fileObject(String id) {
        return PeerReply.json(write(List.of(
                new JsonMember("id", new JsonString(id)),
                new JsonMember("object", new JsonString("file")),
                new JsonMember("bytes", new JsonNumber("120")),
                new JsonMember("created_at", new JsonNumber("1")),
                new JsonMember("filename", new JsonString("input.jsonl")),
                new JsonMember("purpose", new JsonString("batch")),
                new JsonMember("status", new JsonString("processed")))));
    }

    public static BatchObjectBuilder batch() {
        return new BatchObjectBuilder();
    }

    public sealed interface BatchProgress {
        record Validating() implements BatchProgress {}

        record InProgress() implements BatchProgress {}

        record Completed(Optional<String> outputFileId, Optional<String> errorFileId) implements BatchProgress {}

        record Failed() implements BatchProgress {}
    }

    public static final class BatchObjectBuilder {
        private @Nullable String id;
        private @Nullable String inputFileId;
        private @Nullable BatchProgress progress;

        BatchObjectBuilder() {}

        public BatchObjectBuilder id(String id) {
            this.id = id;
            return this;
        }

        public BatchObjectBuilder inputFileId(String inputFileId) {
            this.inputFileId = inputFileId;
            return this;
        }

        public BatchObjectBuilder progress(BatchProgress progress) {
            this.progress = progress;
            return this;
        }

        public PeerReply build() {
            var id = this.id;
            var inputFileId = this.inputFileId;
            var progress = this.progress;
            if (id == null || inputFileId == null || progress == null) {
                throw new IllegalStateException("A batch reply needs an id, an input file and a progress");
            }
            var members = new ArrayList<JsonMember>(List.of(
                    new JsonMember("id", new JsonString(id)),
                    new JsonMember("object", new JsonString("batch")),
                    new JsonMember("endpoint", new JsonString("/v1/responses")),
                    new JsonMember("input_file_id", new JsonString(inputFileId)),
                    new JsonMember("completion_window", new JsonString("24h")),
                    new JsonMember("created_at", new JsonNumber("1"))));
            switch (progress) {
                case BatchProgress.Validating ignored ->
                    members.add(new JsonMember("status", new JsonString("validating")));
                case BatchProgress.InProgress ignored ->
                    members.add(new JsonMember("status", new JsonString("in_progress")));
                case BatchProgress.Completed completed -> {
                    members.add(new JsonMember("status", new JsonString("completed")));
                    completed
                            .outputFileId()
                            .ifPresent(file -> members.add(new JsonMember("output_file_id", new JsonString(file))));
                    completed
                            .errorFileId()
                            .ifPresent(file -> members.add(new JsonMember("error_file_id", new JsonString(file))));
                }
                case BatchProgress.Failed ignored -> members.add(new JsonMember("status", new JsonString("failed")));
            }
            return PeerReply.json(write(members));
        }
    }

    private static String write(List<JsonMember> members) {
        return ResponsesPeerReplies.text(new JsonObject(members));
    }
}
