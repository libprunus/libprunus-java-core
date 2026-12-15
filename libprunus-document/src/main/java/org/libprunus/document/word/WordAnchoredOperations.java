package org.libprunus.document.word;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Anchor;
import org.libprunus.document.OfficeDocumentEditing.Context;
import org.libprunus.document.OfficeDocumentEditing.Guard;
import org.libprunus.document.OfficeDocumentEditing.Position;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeSemanticChanges;
import org.libprunus.document.word.WordDocuments.Action;
import org.libprunus.document.word.WordDocuments.Block;
import org.libprunus.document.word.WordDocuments.Changed;
import org.libprunus.document.word.WordDocuments.Command;
import org.libprunus.document.word.WordDocuments.Comment;
import org.libprunus.document.word.WordDocuments.Delete;
import org.libprunus.document.word.WordDocuments.ExportKind;
import org.libprunus.document.word.WordDocuments.Grid;
import org.libprunus.document.word.WordDocuments.Insert;
import org.libprunus.document.word.WordDocuments.Item;
import org.libprunus.document.word.WordDocuments.Lookup;
import org.libprunus.document.word.WordDocuments.Modification;
import org.libprunus.document.word.WordDocuments.Modified;
import org.libprunus.document.word.WordDocuments.Mutation;
import org.libprunus.document.word.WordDocuments.Page;
import org.libprunus.document.word.WordDocuments.Paragraph;
import org.libprunus.document.word.WordDocuments.Part;
import org.libprunus.document.word.WordDocuments.Presentation;
import org.libprunus.document.word.WordDocuments.Replace;
import org.libprunus.document.word.WordDocuments.Resolution;
import org.libprunus.document.word.WordDocuments.Resolve;
import org.libprunus.document.word.WordDocuments.Rewrite;
import org.libprunus.document.word.WordDocuments.Scope;
import org.libprunus.document.word.WordDocuments.Selection;
import org.libprunus.document.word.WordDocuments.SetCell;
import org.libprunus.document.word.WordDocuments.SetStyle;
import org.libprunus.document.word.WordDocuments.Side;
import org.libprunus.document.word.WordDocuments.Span;
import org.libprunus.document.word.WordDocuments.Stale;
import org.libprunus.document.word.WordDocuments.Structure;
import org.libprunus.document.word.WordDocuments.Track;
import org.libprunus.document.word.WordDocuments.Tracking;
import org.libprunus.document.word.WordDocuments.Unchanged;
import org.libprunus.document.word.WordDocuments.WordEditRequest;
import org.libprunus.document.word.WordDocuments.WordEditResult;
import org.libprunus.document.word.WordDocuments.WordReadRequest;
import org.libprunus.document.word.WordDocuments.WordReading;

// The address-and-expected-text API, projected over the same engine as the typed one.
// Handles are deterministic for the same bytes, so an anchor's address is the handle a fresh read assigns.
final class WordAnchoredOperations {
    private static final long FIRST_REVISION = 0;

    private WordAnchoredOperations() {}

    static WordReading read(WordReadRequest request) throws IOException {
        if (!request.source().format().word()) return new WordReading.Refused(new Refusal(Reason.FORMAT));
        try (var file = OfficeDocumentEditing.open(request.source());
                var parts = new WordParts(file)) {
            var handles = WordHandles.resolve(
                    WordTraversal.of(parts, request.maximumParagraphs()), OfficeDocumentEditing.initial());
            var snapshot = new WordSnapshot(parts, handles);
            String digest = file.revision().digest();
            String search = request.query().search();
            var lookup = new Lookup(
                    request.query().view(),
                    new Selection(Part.BODY, Optional.empty(), Optional.empty()),
                    Presentation.MARKED,
                    WordDocuments.Detail.SUMMARY,
                    search == null || search.isEmpty() ? Optional.empty() : Optional.of(search),
                    new Page(0, Integer.MAX_VALUE));
            var blocks = new ArrayList<Block>();
            for (Item item :
                    new WordReadingViews(parts, snapshot).select(lookup).items()) {
                var markers = new ArrayList<String>();
                for (WordDocuments.Mark mark : item.marks()) markers.add(mark.kind());
                blocks.add(new Block(
                        new Anchor(item.anchor().handle(), digest, item.anchor().expected()),
                        item.style().orElse(""),
                        item.text(),
                        markers));
            }
            var losses = new WordExport(parts, ExportKind.TEXT, false, false)
                    .render()
                    .losses();
            return new WordReading.Read(
                    file.revision(), blocks, losses, new OfficeSemanticChanges(snapshot.semantic()));
        } catch (Rejected failure) {
            return new WordReading.Refused(failure.refusal());
        }
    }

    static WordEditResult edit(WordEditRequest request, OutputStream output) throws IOException {
        WordDocuments.Work work = request.work();
        Anchor anchor = request.anchor();
        Optional<Command> command = command(request.mutation(), anchor);
        if (command.isEmpty()) return new WordEditResult.Refused(new Refusal(Reason.ADDRESS));
        var modification = new Modification(
                work.source(),
                work.maximumParagraphs(),
                new Context(OfficeDocumentEditing.initial(), FIRST_REVISION, work.baseline()),
                new Guard(FIRST_REVISION, List.of(new Position(anchor.address(), anchor.expected()))),
                command.get(),
                request.mutation().tracking());
        var digest = new AtomicReference<>("");
        Modified modified =
                WordEngine.modify(modification, work.target(), output, Optional.of(anchor.revision()), digest::set);
        return switch (modified) {
            case Changed changed -> new WordEditResult.Written(changed.edit().saved());
            case Stale stale -> new WordEditResult.Conflict(current(anchor, digest.get(), stale));
            case Unchanged unchanged -> new WordEditResult.Refused(unchanged.reason());
        };
    }

    private static Anchor current(Anchor anchor, String digest, Stale stale) {
        for (Position position : stale.conflict().current()) {
            if (position.handle().equals(anchor.address())) {
                return new Anchor(anchor.address(), digest, position.expected());
            }
        }
        return new Anchor(anchor.address(), digest, "");
    }

    // The metadata action names no field in an anchor, so it has no typed counterpart here.
    private static Optional<Command> command(Mutation mutation, Anchor anchor) {
        String value = mutation.value();
        int span = Math.max(1, mutation.span());
        Action action = mutation.action();
        return switch (action) {
            case INSERT -> Optional.of(new Insert(Side.BEFORE, List.of(new Paragraph(value, Optional.empty()))));
            case REWRITE -> Optional.of(new Rewrite(value));
            case REPLACE ->
                Optional.of(new Replace(new Span(0, anchor.expected().length()), value));
            case DELETE -> Optional.of(new Delete());
            case STYLE -> Optional.of(new SetStyle(value));
            case CELL -> Optional.of(new SetCell(value));
            case INSERT_ROW -> Optional.of(new Grid(Structure.INSERT_ROW, span, 1, Side.AFTER));
            case DELETE_ROW -> Optional.of(new Grid(Structure.DELETE_ROW, span, 1, Side.AFTER));
            case INSERT_COLUMN -> Optional.of(new Grid(Structure.INSERT_COLUMN, 1, span, Side.AFTER));
            case DELETE_COLUMN -> Optional.of(new Grid(Structure.DELETE_COLUMN, 1, span, Side.AFTER));
            case MERGE -> Optional.of(new Grid(Structure.MERGE, 1, span, Side.AFTER));
            case SPLIT -> Optional.of(new Grid(Structure.SPLIT, 1, 1, Side.AFTER));
            case COMMENT ->
                Optional.of(new Comment(new Span(0, anchor.expected().length()), value, Optional.empty()));
            case TRACK -> Optional.of(new Track(mutation.tracking() == Tracking.ON));
            case ACCEPT -> Optional.of(new Resolve(Resolution.ACCEPT, Scope.LISTED));
            case REJECT -> Optional.of(new Resolve(Resolution.REJECT, Scope.LISTED));
            case METADATA -> Optional.empty();
        };
    }
}
