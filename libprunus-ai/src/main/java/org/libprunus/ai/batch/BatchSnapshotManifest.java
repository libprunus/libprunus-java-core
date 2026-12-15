package org.libprunus.ai.batch;

import static org.libprunus.ai.batch.BatchSnapshotCodec.malformed;
import static org.libprunus.ai.batch.BatchSnapshotTags.TAG_BYTES;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.ArrayList;
import java.util.List;
import org.libprunus.ai.batch.BatchSnapshotCodec.Input;
import org.libprunus.ai.batch.BatchSnapshotCodec.Output;
import org.libprunus.ai.batch.BatchSnapshotTags.FormatTag;
import org.libprunus.ai.batch.BatchSnapshotTags.StrictnessTag;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.identity.BatchId;
import org.libprunus.ai.identity.CustomId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.BatchProtocol;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.core.bytes.Bytes;

record BatchSnapshotManifest(BatchId id, Bytes digest, List<BatchManifest.MemberFacts> members, OperationRoute route) {

    private static final int MINIMUM_MEMBER_BYTES = Integer.BYTES + TAG_BYTES + Integer.BYTES + TAG_BYTES;

    BatchManifest verified(Bytes fileDigest) {
        var manifest = BatchManifest.freeze(id, fileDigest, members, members.size(), route);
        DEFAULT.requireCondition(
                digest.equals(manifest.digest()),
                "batch manifest digest",
                RefusalRule.BINDING,
                "Batch manifest must match the frozen file and member facts");
        return manifest;
    }

    BatchManifest accepted() {
        return new BatchManifest(id, digest, members, members.size(), route);
    }

    static void write(Output output, BatchManifest manifest) {
        output.text(manifest.id().text());
        output.integer(manifest.members().size());
        for (var member : manifest.members()) {
            var facts = manifest.memberFacts(member.id()).orElseThrow();
            output.text(member.id().text());
            var format = facts.decoding().format();
            output.tag(FormatTag.of(format));
            switch (format) {
                case AnswerFormat.Text ignored -> {}
                case AnswerFormat.JsonObject ignored -> {}
                case AnswerFormat.JsonText json -> output.schema(json.schema());
                case AnswerFormat.JsonSchema json -> {
                    output.schema(json.schema());
                    output.tag(StrictnessTag.of(json.strictness()));
                }
            }
            output.integer(facts.decoding().maximumOutputTokens());
            output.optionalTime(facts.notAfter());
        }
    }

    static BatchSnapshotManifest read(Input input, OriginalBatchStage original, int maximumMembers) {
        var id = new BatchId(input.text(), input.bounds());
        int count = input.count();
        if (count == 0 || count > maximumMembers || count > input.remaining() / MINIMUM_MEMBER_BYTES) {
            throw malformed();
        }
        var members = new ArrayList<BatchManifest.MemberFacts>(count);
        for (int ordinal = 0; ordinal < count; ordinal++) {
            var member = new BatchMember(new CustomId(input.text(), input.bounds()), ordinal);
            AnswerFormat format = switch (FormatTag.fromTag(input.tag())) {
                case TEXT -> new AnswerFormat.Text();
                case JSON_OBJECT -> new AnswerFormat.JsonObject();
                case JSON_TEXT -> new AnswerFormat.JsonText(input.schema());
                case JSON_SCHEMA ->
                    new AnswerFormat.JsonSchema(
                            input.schema(), StrictnessTag.fromTag(input.tag()).strictness());
            };
            members.add(new BatchManifest.MemberFacts(
                    member, new BatchProtocol.MemberDecoding(format, input.count()), input.optionalTime()));
        }
        return new BatchSnapshotManifest(id, original.manifestDigest(), members, original.route());
    }
}
