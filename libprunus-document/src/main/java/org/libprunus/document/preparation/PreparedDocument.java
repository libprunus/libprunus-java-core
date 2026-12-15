package org.libprunus.document.preparation;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.template.TemplateContract;
import org.libprunus.document.template.TemplateContract.Consumption;
import org.libprunus.document.template.TemplateContract.FieldDeclaration;
import org.libprunus.document.template.TemplateContract.Position;
import org.libprunus.document.template.TemplateContract.Preparation;
import org.libprunus.document.template.TemplateContract.Projection;
import org.libprunus.document.template.TemplateOutputKind;
import org.libprunus.document.template.TemplateValueMismatch;
import org.libprunus.document.template.TemplateValues;
import org.libprunus.document.template.mapping.PositionFact;
import org.libprunus.document.template.mapping.TemplateValueMapper;
import org.libprunus.document.template.mapping.TemplateValueMapping;
import org.libprunus.document.text.output.TextFill;
import org.libprunus.document.text.output.TextLimits;
import org.libprunus.document.text.output.TextTemplates;
import org.libprunus.document.word.template.WordFill;
import org.libprunus.document.word.template.WordTemplates;

/** The plan is detached before any user code runs, including an output stream's first write. */
public final class PreparedDocument implements Closeable {
    public record TemplateMappingRequest(FieldDeclaration declaration, Projection projection) {}

    public sealed interface TemplateMappingResult {
        record Mapped(TemplateValues values) implements TemplateMappingResult {}

        record Rejected(TemplateValueMismatch reason, Optional<Position> position) implements TemplateMappingResult {}
    }

    public static TemplateMappingResult map(TemplateMappingRequest request) {
        var tree = TemplateValueMapper.projection(request.projection());
        return switch (TemplateValueMapper.map(tree, TemplateValueMapper.fields(request.declaration()))) {
            case TemplateValueMapping.Mapped mapped -> new TemplateMappingResult.Mapped(mapped.values());
            case TemplateValueMapping.Rejected refused ->
                new TemplateMappingResult.Rejected(
                        refused.mismatch().reason(),
                        refused.mismatch().position().map(PositionFact::expose));
        };
    }

    public sealed interface DocumentPreparationRequest {
        Projection projection();

        BooleanSupplier cancelled();

        record Text(TextTemplates.Source source, TextLimits limits, Projection projection, BooleanSupplier cancelled)
                implements DocumentPreparationRequest {}

        record Word(WordTemplates.Source source, Projection projection, BooleanSupplier cancelled)
                implements DocumentPreparationRequest {}
    }

    public sealed interface DocumentPreparation {
        record Ready(PreparedDocument document, Consumption consumption) implements DocumentPreparation {}

        record TextRefused(TextFill.Failure reason) implements DocumentPreparation {}

        record WordRefused(WordFill.Failure reason) implements DocumentPreparation {}

        record SectionRefused(int ordinal, Object diagnostic) implements DocumentPreparation {}
    }

    public sealed interface DocumentWriteResult {
        record Written(long outputBytes) implements DocumentWriteResult {}

        record TextRefused(TextFill.Failure reason) implements DocumentWriteResult {}

        record WordRefused(WordFill.Failure reason) implements DocumentWriteResult {}
    }

    private interface Write {
        DocumentWriteResult emit(MeasuredOutput output) throws IOException;
    }

    private @Nullable Write writer;
    private @Nullable Closeable release;

    private PreparedDocument(Write writer, Closeable release) {
        this.writer = writer;
        this.release = release;
    }

    public static DocumentPreparation prepare(DocumentPreparationRequest request) throws IOException {
        var limits = switch (request) {
            case DocumentPreparationRequest.Text text -> text.limits();
            case DocumentPreparationRequest.Word word ->
                TextLimits.builder().budgets(word.projection().budgets()).build();
        };
        return prepare(
                request, new TextTemplates.Report(java.util.List.of(), limits, TemplateContract.Allowance.SINGLE));
    }

    public static DocumentPreparation prepare(DocumentPreparationRequest request, TextTemplates.Report report)
            throws IOException {
        var outputKind = switch (request) {
            case DocumentPreparationRequest.Text text ->
                switch (text.source().output()) {
                    case PLAIN_TEXT -> TemplateOutputKind.PLAIN_TEXT;
                    case MARKDOWN_SOURCE -> TemplateOutputKind.MARKDOWN;
                };
            case DocumentPreparationRequest.Word ignored -> TemplateOutputKind.WORD;
        };
        var sections = TextTemplates.sections(report, outputKind, request.cancelled());
        if (sections instanceof TextTemplates.Sections.Failed failure) {
            return new DocumentPreparation.SectionRefused(failure.ordinal(), failure.diagnostic());
        }
        var ready = (TextTemplates.Sections.Ready) sections;
        return switch (request) {
            case DocumentPreparationRequest.Text text ->
                switch (TextTemplates.prepare(
                        text.source(), text.limits(), text.projection(), text.cancelled(), ready)) {
                    case Preparation.Refused<TextFill.Failure> failure ->
                        new DocumentPreparation.TextRefused(failure.reason());
                    case Preparation.Ready<TextFill.Failure> plan -> {
                        var prepared = new PreparedDocument(
                                output -> {
                                    var failure = plan.writer().write(output);
                                    return failure.isPresent()
                                            ? new DocumentWriteResult.TextRefused(failure.get())
                                            : new DocumentWriteResult.Written(output.bytes);
                                },
                                plan.release());
                        yield new DocumentPreparation.Ready(prepared, plan.consumption());
                    }
                };
            case DocumentPreparationRequest.Word word ->
                switch (WordTemplates.prepare(
                        word.source(), word.projection(), word.cancelled(), ready, report.remaining())) {
                    case Preparation.Refused<WordFill.Failure> failure ->
                        new DocumentPreparation.WordRefused(failure.reason());
                    case Preparation.Ready<WordFill.Failure> plan -> {
                        var prepared = new PreparedDocument(
                                output -> {
                                    var failure = plan.writer().write(output);
                                    return failure.isPresent()
                                            ? new DocumentWriteResult.WordRefused(failure.get())
                                            : new DocumentWriteResult.Written(output.bytes);
                                },
                                plan.release());
                        yield new DocumentPreparation.Ready(prepared, plan.consumption());
                    }
                };
        };
    }

    public synchronized DocumentWriteResult write(OutputStream output) throws IOException {
        var acquired = writer;
        if (acquired == null) throw new IllegalStateException("Document already consumed or closed");
        writer = null;
        var resources = release;
        try (resources) {
            release = null;
            return acquired.emit(new MeasuredOutput(output));
        }
    }

    @Override
    public synchronized void close() throws IOException {
        writer = null;
        var resources = release;
        release = null;
        if (resources != null) resources.close();
    }

    private static final class MeasuredOutput extends OutputStream {
        private final OutputStream destination;
        private long bytes;

        MeasuredOutput(OutputStream destination) {
            this.destination = destination;
        }

        @Override
        public void write(int value) throws IOException {
            destination.write(value);
            bytes++;
        }

        @Override
        public void write(byte[] buffer, int offset, int length) throws IOException {
            destination.write(buffer, offset, length);
            bytes += length;
        }
    }
}
