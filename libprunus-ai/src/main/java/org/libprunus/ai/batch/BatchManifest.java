package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.libprunus.ai.batch.BatchSnapshotTags.FormatTag;
import org.libprunus.ai.batch.BatchSnapshotTags.PresenceTag;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.identity.BatchId;
import org.libprunus.ai.identity.CustomId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.BatchProtocol.MemberDecoding;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonValue;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;
import org.libprunus.json.Sha256Sink;

public final class BatchManifest {

    private final BatchId id;
    private final Optional<Instant> earliestMemberStart;
    private final Bytes digest;
    private final List<BatchMember> members;
    private final Map<CustomId, MemberFacts> byId;
    private final OperationRoute route;

    static BatchManifest freeze(
            BatchId id, Bytes fileDigest, List<MemberFacts> members, int maximumMembers, OperationRoute route) {
        MessageDigest digest = BatchFileBody.newDigest();
        digest.update(fileDigest.asReadOnlyBuffer());
        ByteBuffer framing = ByteBuffer.allocate(Long.BYTES + Integer.BYTES);
        appendText(digest, framing, id.text());
        for (MemberFacts facts : members) {
            appendText(digest, framing, facts.member.id().text());
            digest.update(
                    framing.clear().putInt(facts.decoding.maximumOutputTokens()).flip());
            var format = facts.decoding.format();
            digest.update((byte) FormatTag.of(format).tag());
            switch (format) {
                case AnswerFormat.Text ignored -> {}
                case AnswerFormat.JsonObject ignored -> {}
                case AnswerFormat.JsonText json -> appendSchema(digest, json.schema());
                case AnswerFormat.JsonSchema json -> {
                    appendSchema(digest, json.schema());
                    appendText(digest, framing, json.strictness().spelling());
                }
            }
            digest.update((byte) PresenceTag.of(facts.notAfter.isPresent()).tag());
            facts.notAfter.ifPresent(value -> digest.update(framing.clear()
                    .putLong(value.getEpochSecond())
                    .putInt(value.getNano())
                    .flip()));
        }
        return new BatchManifest(id, Bytes.copyOf(digest.digest()), members, maximumMembers, route);
    }

    private static void appendText(MessageDigest digest, ByteBuffer framing, String value) {
        byte[] text = value.getBytes(StandardCharsets.UTF_8);
        digest.update(framing.clear().putInt(text.length).flip());
        digest.update(text);
    }

    private static void appendSchema(MessageDigest digest, JsonValue schema) {
        var schemaDigest = Sha256Sink.open();
        if (!(JsonWriter.canonical(schema, JsonOutput.digestOnly(schemaDigest)) instanceof JsonWriteResult.Digested)) {
            throw BatchFileBody.exceeded();
        }
        digest.update(schemaDigest.finish().asReadOnlyBuffer());
    }

    BatchManifest(BatchId id, Bytes digest, List<MemberFacts> members, int maximumMembers, OperationRoute route) {
        this.id = require(id, "batch id", DEFAULT);
        this.digest = require(digest, "manifest digest", DEFAULT);
        DEFAULT.requireSha256(digest, "manifest digest");
        String subject = "manifest members";
        var supplied = require(members, subject, DEFAULT, PLURAL);
        int count = supplied.size();
        requireItemCount(count, subject, maximumMembers, ITEM_COUNT);
        DEFAULT.requireNonempty(count > 0, subject);
        List<BatchMember> ordered = new ArrayList<>(count);
        Map<CustomId, MemberFacts> indexed = HashMap.newHashMap(count);
        Optional<Instant> earliest = Optional.empty();
        int ordinal = 0;
        for (MemberFacts facts : supplied) {
            BatchMember member = require(facts, "manifest member", DEFAULT).member();
            DEFAULT.requireCondition(
                    member.ordinal() == ordinal,
                    "member ordinal",
                    RefusalRule.CONSTRAINT,
                    "Member ordinal must match original list order");
            DEFAULT.requireCondition(
                    indexed.putIfAbsent(member.id(), facts) == null,
                    "member id",
                    RefusalRule.DUPLICATE,
                    "Member id must be unique in the manifest");
            if (facts.notAfter().isPresent()
                    && (earliest.isEmpty() || facts.notAfter().orElseThrow().isBefore(earliest.orElseThrow()))) {
                earliest = facts.notAfter();
            }
            ordinal++;
            ordered.add(member);
        }
        earliestMemberStart = earliest;
        this.members = Collections.unmodifiableList(ordered);
        byId = Collections.unmodifiableMap(indexed);
        this.route = require(route, "operation route", DEFAULT);
    }

    Optional<Instant> earliestMemberStart() {
        return earliestMemberStart;
    }

    void requireCutoff(Optional<Instant> cutoff) {
        DEFAULT.requireCondition(
                earliestMemberStart.equals(cutoff),
                "batch stage cutoff",
                RefusalRule.BINDING,
                "Stage cutoff must match the earliest member start");
    }

    public BatchId id() {
        return id;
    }

    public Bytes digest() {
        return digest;
    }

    public List<BatchMember> members() {
        return members;
    }

    @NotApi
    public Optional<OriginalDecoding> decoding(BatchMember member) {
        MemberFacts facts = byId.get(require(member, "batch member", DEFAULT).id());
        return facts != null && facts.member().equals(member)
                ? Optional.of(new OriginalDecoding(facts.decoding(), route))
                : Optional.empty();
    }

    Optional<BatchMember> member(CustomId id) {
        return memberFacts(id).map(MemberFacts::member);
    }

    Optional<MemberFacts> memberFacts(CustomId id) {
        return Optional.ofNullable(byId.get(require(id, "member id", DEFAULT)));
    }

    @NotApi
    public record OriginalDecoding(MemberDecoding decoding, OperationRoute route) {

        public OriginalDecoding {
            require(decoding, "member decoding facts", DEFAULT);
            require(route, "operation route", DEFAULT);
        }
    }

    record MemberFacts(BatchMember member, MemberDecoding decoding, Optional<Instant> notAfter) {

        MemberFacts {
            require(member, "manifest member", DEFAULT);
            require(decoding, "member decoding facts", DEFAULT);
            require(notAfter, "member cutoff", DEFAULT);
        }
    }
}
