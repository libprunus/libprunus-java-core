package org.libprunus.document.word;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Conflict;
import org.libprunus.document.OfficeDocumentEditing.Edit;
import org.libprunus.document.OfficeDocumentEditing.Format;
import org.libprunus.document.OfficeDocumentEditing.Position;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeDocumentEditing.Revision;
import org.libprunus.document.OfficeDocumentEditing.Saved;
import org.libprunus.document.OfficeDocumentEditing.Source;
import org.libprunus.document.OfficeSemanticChanges;
import org.libprunus.document.word.WordDocuments.Changed;
import org.libprunus.document.word.WordDocuments.Export;
import org.libprunus.document.word.WordDocuments.Exported;
import org.libprunus.document.word.WordDocuments.Found;
import org.libprunus.document.word.WordDocuments.Inspection;
import org.libprunus.document.word.WordDocuments.Modification;
import org.libprunus.document.word.WordDocuments.Modified;
import org.libprunus.document.word.WordDocuments.NotProduced;
import org.libprunus.document.word.WordDocuments.Produced;
import org.libprunus.document.word.WordDocuments.Reading;
import org.libprunus.document.word.WordDocuments.Report;
import org.libprunus.document.word.WordDocuments.Stale;
import org.libprunus.document.word.WordDocuments.Tracking;
import org.libprunus.document.word.WordDocuments.Unchanged;
import org.libprunus.document.word.WordDocuments.Unreadable;
import org.libprunus.document.word.WordHandles.Handled;

// The three entry points over one document: look at it, change it, or render it.
final class WordEngine {
    private WordEngine() {}

    static Reading inspect(Inspection request) throws IOException {
        Source source = request.source();
        if (!source.format().word()) return new Unreadable(new Refusal(Reason.FORMAT));
        try (var file = OfficeDocumentEditing.open(source);
                var parts = new WordParts(file)) {
            var handles = WordHandles.resolve(
                    WordTraversal.of(parts, request.maximumParagraphs()),
                    request.context().index());
            var snapshot = new WordSnapshot(parts, handles);
            Map<String, String> semantic = snapshot.semantic();
            OfficeSemanticChanges baseline = request.context().index().nodes().isEmpty()
                    ? new OfficeSemanticChanges(semantic)
                    : request.context().baseline();
            WordReadingViews.Selected selected = new WordReadingViews(parts, snapshot).select(request.lookup());
            return new Found(new Report(
                    file.info(),
                    handles.index(),
                    baseline,
                    selected.items(),
                    selected.next(),
                    baseline.sinceOpen(semantic)));
        } catch (Rejected failure) {
            return new Unreadable(failure.refusal());
        }
    }

    static Modified modify(Modification request, Format target, OutputStream output) throws IOException {
        return modify(request, target, output, Optional.empty(), digest -> {});
    }

    // A caller that pins the digest of the file it read gets a stale outcome for any other digest.
    static Modified modify(
            Modification request,
            Format target,
            OutputStream output,
            Optional<String> expectedDigest,
            Consumer<String> actualDigest)
            throws IOException {
        Source source = request.source();
        if (!source.format().word()) return new Unchanged(new Refusal(Reason.FORMAT));
        int limit = request.maximumParagraphs();
        try (var file = OfficeDocumentEditing.open(source);
                var parts = new WordParts(file)) {
            file.requireEditable(target);
            actualDigest.accept(file.revision().digest());
            var handles = WordHandles.resolve(
                    WordTraversal.of(parts, limit), request.context().index());
            var snapshot = new WordSnapshot(parts, handles);
            Map<String, String> contents = snapshot.contents();
            long revision = request.context().revision();
            Optional<Conflict> conflict = OfficeDocumentEditing.conflict(request.guard(), revision, contents);
            if (conflict.isEmpty()
                    && expectedDigest.isPresent()
                    && !expectedDigest.get().equals(file.revision().digest())) {
                conflict = Optional.of(
                        new Conflict(revision, current(request.guard().positions(), contents), List.of()));
            }
            if (conflict.isPresent()) return new Stale(conflict.get());

            var mutation =
                    new WordMutation(parts, handles, snapshot.commentHandles(), request.tracking() == Tracking.ON);
            parts.touch(parts.main());
            WordMutation.Result result =
                    mutation.apply(request.command(), request.guard().positions());

            var carried = WordHandles.carry(WordTraversal.of(parts, limit), handles.index());
            var after = new WordSnapshot(parts, carried);
            for (WordMutation.Planned planned : mutation.planned()) {
                if (!after.model(planned.paragraph()).text().equals(planned.text())) {
                    throw new Rejected(Reason.SELF_CHECK);
                }
            }
            Map<String, String> expected = after.semantic();
            Revision saved = file.save(
                    parts::write,
                    candidate -> reopened(candidate, carried.index(), limit),
                    expected,
                    parts.delta(),
                    output);
            var changes = request.context().baseline().sinceOpen(expected);
            var summary = new Saved(saved, changes, result.synchronizedRanges(), result.unsynchronizedRanges());
            return new Changed(new Edit(summary, carried.index(), positions(request, handles, after)));
        } catch (Rejected failure) {
            return new Unchanged(failure.refusal());
        }
    }

    private static Map<String, String> reopened(
            OfficeDocumentEditing candidate, OfficeDocumentEditing.Index index, int limit) throws IOException {
        try (var reopened = new WordParts(candidate)) {
            var handles = WordHandles.resolve(WordTraversal.of(reopened, limit), index);
            return new WordSnapshot(reopened, handles).semantic();
        }
    }

    private static List<Position> current(List<Position> requested, Map<String, String> contents) {
        var current = new ArrayList<Position>(requested.size());
        for (Position position : requested) {
            String actual = contents.get(position.handle());
            if (actual != null) current.add(new Position(position.handle(), actual));
        }
        return current;
    }

    // The positions a caller needs next: those it named that survive, and every handle the edit created.
    private static List<Position> positions(Modification request, WordHandles before, WordSnapshot after) {
        Map<String, String> contents = after.contents();
        List<Position> positions = current(request.guard().positions(), contents);
        Set<String> known = new HashSet<>();
        for (Handled node : before.nodes()) known.add(node.handle());
        for (Position position : positions) known.add(position.handle());
        var all = new ArrayList<>(positions);
        for (Handled node : after.handles().nodes()) {
            if (!known.contains(node.handle()))
                all.add(new Position(node.handle(), contents.getOrDefault(node.handle(), "")));
        }
        return all;
    }

    static Exported export(Export request, OutputStream output) throws IOException {
        Source source = request.source();
        if (!source.format().word()) return new NotProduced(new Refusal(Reason.FORMAT));
        try (var file = OfficeDocumentEditing.open(source);
                var parts = new WordParts(file)) {
            WordHandles.resolve(WordTraversal.of(parts, request.maximumParagraphs()), OfficeDocumentEditing.initial());
            WordParts view = parts.detached();
            WordRevisions.resolveAll(view, true);
            WordExport.Output rendered =
                    new WordExport(view, request.kind(), request.comments(), request.footnotes()).render();
            byte[] bytes = rendered.text().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > source.limits().maximumBytes()) {
                return new NotProduced(new Refusal(Reason.OUTPUT_BYTES));
            }
            output.write(bytes);
            return new Produced(rendered.losses());
        } catch (Rejected failure) {
            return new NotProduced(failure.refusal());
        }
    }
}
