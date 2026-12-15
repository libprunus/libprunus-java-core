package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import org.libprunus.ai.identity.CustomId;

public final class RetrievalPage {

    private final List<BatchMemberResult> members;
    private final ReadCheckpoint checkpoint;
    private final RetrievalUsage used;
    private final List<CustomId> conflicts;
    private final List<BatchMemberResult> lateMembers;

    public RetrievalPage(List<BatchMemberResult> members, ReadCheckpoint checkpoint, RetrievalUsage used) {
        this(members, checkpoint, used, List.of(), List.of());
    }

    RetrievalPage(
            List<BatchMemberResult> members,
            ReadCheckpoint checkpoint,
            RetrievalUsage used,
            List<CustomId> conflicts,
            List<BatchMemberResult> lateMembers) {
        this.checkpoint = require(checkpoint, "read checkpoint", DEFAULT);
        this.used = require(used, "retrieval usage", DEFAULT);
        this.members = checked(members, "retrieved members", used.records());
        this.conflicts = checked(conflicts, "conflicting members", used.records());
        this.lateMembers = checked(lateMembers, "late members", used.records());
    }

    public List<BatchMemberResult> members() {
        return members;
    }

    public ReadCheckpoint checkpoint() {
        return checkpoint;
    }

    public RetrievalUsage used() {
        return used;
    }

    public List<CustomId> conflicts() {
        return conflicts;
    }

    public List<BatchMemberResult> lateMembers() {
        return lateMembers;
    }

    private static <T> List<T> checked(List<T> values, String subject, int maximum) {
        requireItemCount(require(values, subject, DEFAULT, PLURAL).size(), subject, maximum, ITEM_COUNT);
        return DEFAULT.copyOf(values, subject);
    }
}
