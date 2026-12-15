package org.libprunus.ai.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.protocol.ProtocolPlan.ProjectedBlock;
import org.libprunus.ai.protocol.ProtocolPlan.ProjectionProblem;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.request.NamedValue;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonWriter;

final class RequestBlocks {
    private final CompiledBlockProjection projection;
    private final List<ProjectedBlock> blocks = new ArrayList<>();
    private int remaining;
    private @Nullable ProjectionProblem problem;

    RequestBlocks(CompiledBlockProjection projection, int maximumBytes) {
        this.projection = projection;
        remaining = maximumBytes;
    }

    Optional<ProjectionProblem> project(Generation input) {
        if (remaining <= 0) {
            return Optional.of(ProjectionProblem.TOO_LARGE);
        }
        add(
                ProjectedBlock.Kind.INSTRUCTION,
                BlockEncoding.from(JsonWriter.canonical(
                        new JsonString(input.instruction().text()), remaining, JsonOutput.bytes(remaining))));
        bindings(ProjectedBlock.Kind.VERSION_CONTEXT, input.versionContext());
        for (var media : input.media()) {
            if (problem != null || !reserve(media.content().size())) {
                return Optional.ofNullable(problem);
            }
            blocks.add(new ProjectedBlock.Media(media));
        }
        input.runInstructions().ifPresent(run -> {
            if (problem == null) {
                addText(ProjectedBlock.Kind.RUN_INSTRUCTIONS, run.utf8());
            }
        });
        bindings(ProjectedBlock.Kind.SHARED, input.shared());
        bindings(ProjectedBlock.Kind.TURN, input.turn());
        return Optional.ofNullable(problem);
    }

    List<ProjectedBlock> freeze() {
        return List.copyOf(blocks);
    }

    private void bindings(ProjectedBlock.Kind kind, List<NamedValue> values) {
        for (var value : values) {
            if (problem != null) {
                return;
            }
            if (remaining == 0) {
                problem = ProjectionProblem.TOO_LARGE;
                return;
            }
            add(kind, projection.projectBinding(value, remaining));
        }
    }

    private void add(ProjectedBlock.Kind kind, BlockEncoding encoded) {
        switch (encoded) {
            case BlockEncoding.Written written -> addText(kind, written.bytes());
            case BlockEncoding.Problem failure ->
                problem = switch (failure) {
                    case BINDING_MISMATCH -> ProjectionProblem.BINDING_MISMATCH;
                    case INVALID -> ProjectionProblem.INVALID;
                    case TOO_LARGE -> ProjectionProblem.TOO_LARGE;
                };
        }
    }

    private void addText(ProjectedBlock.Kind kind, Bytes bytes) {
        if (reserve(bytes.size())) {
            blocks.add(new ProjectedBlock.Text(kind, bytes));
        }
    }

    private boolean reserve(int size) {
        if (size > remaining) {
            problem = ProjectionProblem.TOO_LARGE;
            return false;
        }
        remaining -= size;
        return true;
    }
}
