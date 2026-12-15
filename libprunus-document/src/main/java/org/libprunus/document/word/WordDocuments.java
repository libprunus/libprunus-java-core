package org.libprunus.document.word;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.libprunus.document.OfficeDocumentEditing.Anchor;
import org.libprunus.document.OfficeDocumentEditing.Conflict;
import org.libprunus.document.OfficeDocumentEditing.Context;
import org.libprunus.document.OfficeDocumentEditing.Edit;
import org.libprunus.document.OfficeDocumentEditing.Format;
import org.libprunus.document.OfficeDocumentEditing.Guard;
import org.libprunus.document.OfficeDocumentEditing.Index;
import org.libprunus.document.OfficeDocumentEditing.Info;
import org.libprunus.document.OfficeDocumentEditing.Position;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Revision;
import org.libprunus.document.OfficeDocumentEditing.Saved;
import org.libprunus.document.OfficeDocumentEditing.Source;
import org.libprunus.document.OfficeSemanticChanges;
import org.libprunus.document.template.TemplateContract.FieldDeclaration;
import org.libprunus.document.template.TemplateContract.TemplateSyntax;
import org.libprunus.document.template.TemplateValues;
import org.libprunus.document.word.inspection.WordInspection;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.markdown.WordConversion;
import org.libprunus.document.word.markdown.content.WordMarkdownConversion;
import org.libprunus.document.word.template.WordFill;
import org.libprunus.document.word.template.WordTemplates;

public final class WordDocuments {
    private WordDocuments() {}

    public enum View {
        OUTLINE,
        BLOCKS,
        ELEMENTS,
        METADATA,
        SETTINGS,
        COMMENTS,
        REVISIONS,
        FINAL,
        SEARCH,
        TEXT,
        MARKDOWN,
        DIFF
    }

    public enum Action {
        INSERT,
        REWRITE,
        REPLACE,
        DELETE,
        STYLE,
        CELL,
        INSERT_ROW,
        DELETE_ROW,
        INSERT_COLUMN,
        DELETE_COLUMN,
        MERGE,
        SPLIT,
        COMMENT,
        TRACK,
        ACCEPT,
        REJECT,
        METADATA
    }

    public enum Tracking {
        OFF,
        ON
    }

    public enum Detail {
        SUMMARY,
        RUNS,
        XML
    }

    public enum Presentation {
        MARKED,
        ORIGINAL,
        FINAL
    }

    public enum Side {
        BEFORE,
        AFTER,
        INSIDE_END
    }

    public enum Part {
        BODY,
        HEADER,
        FOOTER,
        FOOTNOTE,
        ENDNOTE,
        COMMENT,
        ALL
    }

    public enum Structure {
        INSERT_ROW,
        DELETE_ROW,
        INSERT_COLUMN,
        DELETE_COLUMN,
        MERGE,
        SPLIT
    }

    public enum Resolution {
        ACCEPT,
        REJECT
    }

    public enum Scope {
        LISTED,
        ALL
    }

    public enum ExportKind {
        TEXT,
        MARKDOWN
    }

    public record Query(View view, String search) {}

    public record WordReadRequest(Source source, int maximumParagraphs, Query query) {}

    public record Block(Anchor anchor, String style, String text, List<String> markers) {}

    public sealed interface WordReading {
        record Read(Revision revision, List<Block> blocks, List<String> losses, OfficeSemanticChanges baseline)
                implements WordReading {}

        record Refused(Refusal reason) implements WordReading {}
    }

    public record Mutation(Action action, String value, Tracking tracking, int span) {
        public Mutation(Action action, String value) {
            this(action, value, Tracking.OFF, 1);
        }
    }

    public record Work(Source source, int maximumParagraphs, Format target, OfficeSemanticChanges baseline) {}

    public record WordEditRequest(Work work, Anchor anchor, Mutation mutation) {}

    public sealed interface WordEditResult {
        record Written(Saved saved) implements WordEditResult {}

        record Conflict(Anchor current) implements WordEditResult {}

        record Refused(Refusal reason) implements WordEditResult {}
    }

    public record Selection(Part part, Optional<String> owner, Optional<String> handle) {}

    public record Page(int offset, int count) {}

    public record Lookup(
            View view,
            Selection selection,
            Presentation presentation,
            Detail detail,
            Optional<String> search,
            Page page) {}

    public record Inspection(Source source, int maximumParagraphs, Context context, Lookup lookup) {}

    public record Mark(String kind, int from, int to, Optional<String> reference) {}

    public record Run(int from, int to, String text, Map<String, String> properties, List<Mark> marks) {
        public Run {
            properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
            marks = List.copyOf(marks);
        }
    }

    public record Item(
            Position anchor,
            String kind,
            String text,
            Optional<String> style,
            Optional<Integer> level,
            Optional<String> numbering,
            List<Mark> marks,
            List<Run> runs,
            Optional<String> xml,
            Map<String, String> attributes) {
        public Item {
            marks = List.copyOf(marks);
            runs = List.copyOf(runs);
            attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
        }
    }

    public record Report(
            Info info,
            Index index,
            OfficeSemanticChanges baseline,
            List<Item> items,
            Optional<Integer> next,
            List<OfficeSemanticChanges.Change> changes) {
        public Report {
            items = List.copyOf(items);
            changes = List.copyOf(changes);
        }
    }

    public sealed interface Reading {}

    public record Found(Report report) implements Reading {}

    public record Unreadable(Refusal reason) implements Reading {}

    public record Span(int from, int to) {}

    public record Paragraph(String text, Optional<String> style) {}

    public record Insert(Side side, List<Paragraph> paragraphs) implements Command {
        public Insert {
            paragraphs = List.copyOf(paragraphs);
        }
    }

    public record Replace(Span span, String text) implements Command {}

    public record Rewrite(String text) implements Command {}

    public record Delete() implements Command {}

    public record SetStyle(String style) implements Command {}

    public record SetCell(String text) implements Command {}

    public record Grid(Structure action, int rows, int columns, Side side) implements Command {}

    public record Comment(Span span, String text, Optional<String> author) implements Command {}

    public record Track(boolean enabled) implements Command {}

    public record Resolve(Resolution resolution, Scope scope) implements Command {}

    public record Metadata(Map<String, String> fields) implements Command {
        public Metadata {
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        }
    }

    public sealed interface Command {}

    public record Modification(
            Source source, int maximumParagraphs, Context context, Guard guard, Command command, Tracking tracking) {}

    public sealed interface Modified {}

    public record Changed(Edit edit) implements Modified {}

    public record Stale(Conflict conflict) implements Modified {}

    public record Unchanged(Refusal reason) implements Modified {}

    public record Export(Source source, int maximumParagraphs, ExportKind kind, boolean comments, boolean footnotes) {}

    public sealed interface Exported {}

    public record Produced(List<String> losses) implements Exported {
        public Produced {
            losses = List.copyOf(losses);
        }
    }

    public record NotProduced(Refusal reason) implements Exported {}

    public static Reading inspectContent(Inspection request) throws IOException {
        return WordEngine.inspect(request);
    }

    public static Modified modify(Modification request, OutputStream output) throws IOException {
        return WordEngine.modify(request, request.source().format(), output);
    }

    public static Exported export(Export request, OutputStream output) throws IOException {
        return WordEngine.export(request, output);
    }

    public static WordReading read(WordReadRequest request) throws IOException {
        return WordAnchoredOperations.read(request);
    }

    public static WordEditResult edit(WordEditRequest request, OutputStream output) throws IOException {
        return WordAnchoredOperations.edit(request, output);
    }

    public record FillRequest(WordTemplates.Source source, TemplateValues values, OutputStream output) {}

    public static WordInspection inspect(
            InputStream input, WordLimits limits, FieldDeclaration declaration, TemplateSyntax syntax)
            throws IOException {
        return WordTemplates.inspect(input, limits, declaration, syntax);
    }

    public static WordFill fill(FillRequest request) throws IOException {
        return WordTemplates.fill(request.source(), request.values(), request.output());
    }

    public static WordConversion fromMarkdown(String markdown, WordLimits limits, OutputStream out) throws IOException {
        return WordMarkdownConversion.convert(markdown, limits, out);
    }
}
