package org.libprunus.document.text;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hwpf.HWPFDocument;
import org.libprunus.core.text.Utf8;
import org.libprunus.document.DocumentRefusal;
import org.libprunus.document.markdown.MarkdownBudget;
import org.libprunus.document.markdown.MarkdownParse;
import org.libprunus.document.markdown.MarkdownParsing;
import org.libprunus.document.markdown.MarkdownPlainText;
import org.libprunus.document.rendering.MarkdownRefusal;
import org.libprunus.document.rendering.ScalarText;
import org.libprunus.document.word.body.WordBodyLimits;
import org.libprunus.document.word.body.WordBodyReading;
import org.libprunus.document.word.body.WordBodyText;
import org.libprunus.document.word.inspection.WordRejection;
import org.libprunus.file.FileContentDetector;
import org.libprunus.file.OfficePackageRequest;

public final class TextExtraction {
    private TextExtraction() {}

    public static FileContentDetector legacyWordDetector() {
        return LegacyWordDetector.INSTANCE;
    }

    public static TextExtractionResult extract(TextExtractionRequest request) throws IOException {
        TextInputFormat format = TextInputFormat.fromOriginalName(request.originalName());
        TextExtractionResult result = switch (format) {
            case UNSUPPORTED -> refused(TextExtractionRefusal.UNSUPPORTED_INPUT);
            case CSV, JSON, TXT -> text(TextInputFormat.TXT, request);
            case MARKDOWN -> text(format, request);
            case DOC, PDF -> binary(format, request);
            case DOCX, DOCM ->
                request.cancelled().getAsBoolean()
                        ? new TextExtractionResult.Cancelled()
                        : word(request, wordFormat(format));
        };
        if (result instanceof TextExtractionResult.Extracted complete) {
            var flags = request.characterPolicy().flaggedCodePoints(complete.text());
            if (!flags.isEmpty()) return new TextExtractionResult.Extracted(complete.text(), complete.pages(), flags);
        }
        return result;
    }

    private static TextExtractionResult binary(TextInputFormat format, TextExtractionRequest request)
            throws IOException {
        if (request.cancelled().getAsBoolean()) return new TextExtractionResult.Cancelled();
        var source = new BoundedExtractionInput(request);
        byte[] bytes;
        try {
            bytes = source.readAllBytes();
        } catch (BoundedExtractionInput.InputLimit exceeded) {
            return refused(TextExtractionRefusal.INPUT_LIMIT);
        }
        var output = new TextExtractionOutput(request);
        try {
            if (format == TextInputFormat.PDF) {
                try (var document = Loader.loadPDF(bytes)) {
                    if (document.isEncrypted()) return refused(TextExtractionRefusal.INVALID_INPUT);
                    var pages = new PageText(output);
                    pages.setSortByPosition(request.keepLayout());
                    pages.writeText(document, pages.target());
                    return pages.complete(document.getNumberOfPages());
                }
            }
            try (var document = new HWPFDocument(new ByteArrayInputStream(bytes))) {
                var range = document.getRange();
                var fields = new ArrayDeque<Boolean>();
                for (int index = 0; index < range.numCharacterRuns(); index++) {
                    var run = range.getCharacterRun(index);
                    output.checkCancelled();
                    if (run.isMarkedDeleted() || run.isVanished() || run.isObj() || run.isOle2()) continue;
                    var text = run.text();
                    var visible = new StringBuilder();
                    for (int offset = 0; offset < text.length(); offset++) {
                        char character = text.charAt(offset);
                        switch (character) {
                            case 19 -> fields.push(false);
                            case 20 -> {
                                if (fields.isEmpty()) return refused(TextExtractionRefusal.INVALID_INPUT);
                                fields.pop();
                                fields.push(fields.isEmpty() || fields.element());
                            }
                            case 21 -> {
                                if (fields.isEmpty()) return refused(TextExtractionRefusal.INVALID_INPUT);
                                fields.pop();
                            }
                            default -> {
                                if (!fields.isEmpty() && !fields.element() || run.isFldVanished()) continue;
                                if (character == 11 || character == 13 || character == 7) visible.append((char) 10);
                                else if (character == 9 || character >= 32) visible.append(character);
                            }
                        }
                    }
                    output.append(visible.toString());
                }
                if (!fields.isEmpty()) return refused(TextExtractionRefusal.INVALID_INPUT);
                return output.finish();
            }
        } catch (TextExtractionOutput.Stopped stopped) {
            return stopped.result;
        } catch (IOException | IllegalArgumentException | org.apache.poi.EncryptedDocumentException invalid) {
            // Read the source outside this handler so I/O failures on the input stream propagate to the caller.
            return refused(TextExtractionRefusal.INVALID_INPUT);
        }
    }

    private static final class PageText extends PDFTextStripper {
        private final List<TextExtractionResult.Page> pages = new ArrayList<>();
        private final TextExtractionOutput sink;
        private int offset;
        private int from;

        PageText(TextExtractionOutput sink) throws IOException {
            this.sink = sink;
            setPageStart("");
            setPageEnd("");
            setLineSeparator("\n");
        }

        Writer target() {
            return new Writer() {
                @Override
                public void write(char[] buffer, int start, int size) {
                    sink.append(new String(buffer, start, size));
                }

                @Override
                public void flush() {}

                @Override
                public void close() {}
            };
        }

        private void emptyThrough(int count) {
            while (pages.size() < count) {
                sink.checkCancelled();
                pages.add(new TextExtractionResult.Page(offset, offset));
            }
        }

        @Override
        protected void startPage(PDPage page) throws IOException {
            emptyThrough(getCurrentPageNo() - 1);
            from = sink.text.length();
            super.startPage(page);
        }

        @Override
        protected void endPage(PDPage page) throws IOException {
            super.endPage(page);
            int to = offset + sink.text.codePointCount(from, sink.text.length());
            pages.add(new TextExtractionResult.Page(offset, to));
            offset = to;
        }

        TextExtractionResult complete(int count) {
            emptyThrough(count);
            var complete = (TextExtractionResult.Extracted) sink.finish();
            return new TextExtractionResult.Extracted(complete.text(), pages, List.of());
        }
    }

    private static TextExtractionResult text(TextInputFormat format, TextExtractionRequest request) throws IOException {
        long inputLimit = request.limits().maximumInputBytes();
        TextDecodeResult result = TextDecoding.decide(TextDecodeRequest.builder()
                .input(request.input())
                .maximumInputBytes(inputLimit)
                .maximumCharacters(Math.toIntExact(inputLimit))
                .cancelled(request.cancelled())
                .build());
        return switch (result) {
            case TextDecodeResult.Decoded decoded -> emit(format, decoded.text(), request);
            case TextDecodeResult.Cancelled ignored -> new TextExtractionResult.Cancelled();
            case TextDecodeResult.Refused failure ->
                switch (failure.reason()) {
                    case INVALID_ENCODING -> refused(TextExtractionRefusal.INVALID_INPUT);
                    case INPUT_LIMIT, CHARACTER_LIMIT -> refused(TextExtractionRefusal.INPUT_LIMIT);
                };
        };
    }

    private static TextExtractionResult emit(TextInputFormat format, String source, TextExtractionRequest request) {
        TextExtractionOutput output = new TextExtractionOutput(request);
        try {
            if (format == TextInputFormat.TXT) {
                output.appendNormalized(source);
                return output.finish();
            }

            MarkdownBudget budget = MarkdownBudget.create(request.limits().markdown(), request.cancelled());
            return switch (MarkdownParsing.parseDecoded(source, budget)) {
                case MarkdownParse.Refused failure -> markdownRefusal(failure.reason());
                case MarkdownParse.Parsed parsed -> {
                    MarkdownPlainText.append(parsed.tree(), output::append);
                    yield output.finish();
                }
            };
        } catch (TextExtractionOutput.Stopped stopped) {
            return stopped.result;
        }
    }

    private static TextExtractionResult markdownRefusal(MarkdownRefusal reason) {
        return switch (reason) {
            case SOURCE_LIMIT -> loggedByParser(TextExtractionRefusal.INPUT_LIMIT);
            case NESTING_LIMIT, NODE_LIMIT, TABLE_LIMIT -> loggedByParser(TextExtractionRefusal.STRUCTURAL_LIMIT);
            case CANCELLED -> new TextExtractionResult.Cancelled();
            case TOTAL_CHARACTERS,
                    RETAINED_SOURCE_CHARACTERS,
                    MEMBER_SOURCE_CHARACTERS,
                    MEMBER_TABLE_CELLS,
                    PARSER_TABLE_CELLS,
                    PARSER_NESTING,
                    LIST_DEPTH,
                    RETAINED_ALLOWANCE,
                    SCALAR_MARKDOWN -> throw new IllegalStateException("Unexpected Markdown parse result: " + reason);
        };
    }

    private static OfficePackageRequest.Format wordFormat(TextInputFormat format) {
        return format == TextInputFormat.DOCM
                ? OfficePackageRequest.Format.MACRO_ENABLED
                : OfficePackageRequest.Format.STANDARD;
    }

    private static TextExtractionResult word(TextExtractionRequest request, OfficePackageRequest.Format format)
            throws IOException {
        WordBodyLimits bodyLimits = WordBodyLimits.builder()
                .maximumOutputBytes(request.limits().maximumOutputBytes())
                .cancelled(request.cancelled())
                .build();
        WordBodyReading reading;
        try {
            reading = WordBodyText.read(
                    new BoundedExtractionInput(request), request.limits().word(), bodyLimits, format);
        } catch (BoundedExtractionInput.InputLimit exceeded) {
            if (exceeded.getSuppressed().length != 0) throw exceeded;
            return refused(TextExtractionRefusal.INPUT_LIMIT);
        }
        if (request.cancelled().getAsBoolean()) return new TextExtractionResult.Cancelled();
        return switch (reading) {
            case WordBodyReading.Read body -> new TextExtractionResult.Extracted(body.text());
            case WordBodyReading.Rejected rejected -> refused(packageRefusal(rejected.reason()));
            case WordBodyReading.Refused failure ->
                refused(
                        switch (failure.reason()) {
                            case UNSUPPORTED_BODY_STRUCTURE -> TextExtractionRefusal.WORD_UNSUPPORTED_BODY_STRUCTURE;
                            case VISIBILITY_UNDETERMINED -> TextExtractionRefusal.WORD_VISIBILITY_UNDETERMINED;
                        });
            case WordBodyReading.StructureLimit failure ->
                refused(
                        switch (failure.limit()) {
                            case DEPTH, NODES -> TextExtractionRefusal.STRUCTURAL_LIMIT;
                        });
            case WordBodyReading.OutputLimit ignored -> refused(TextExtractionRefusal.OUTPUT_LIMIT);
            case WordBodyReading.Cancelled ignored -> new TextExtractionResult.Cancelled();
        };
    }

    private static TextExtractionRefusal packageRefusal(WordRejection reason) {
        return switch (reason) {
            case TOO_LARGE -> TextExtractionRefusal.INPUT_LIMIT;
            case NOT_A_WORD_DOCUMENT -> TextExtractionRefusal.INVALID_INPUT;
            case TOO_COMPLEX -> TextExtractionRefusal.STRUCTURAL_LIMIT;
            case ENCRYPTED -> TextExtractionRefusal.WORD_ENCRYPTED;
            case UNPACKED_TOO_LARGE -> TextExtractionRefusal.WORD_EXPANDED_LIMIT;
            case TOO_MANY_PACKAGE_ENTRIES -> TextExtractionRefusal.WORD_MEMBER_LIMIT;
            case RELATIONSHIPS_UNREADABLE -> TextExtractionRefusal.WORD_RELATIONSHIPS_UNREADABLE;
            case XML_DTD_FORBIDDEN -> TextExtractionRefusal.WORD_XML_DTD_FORBIDDEN;
            case AMBIGUOUS_PACKAGE_MEMBER -> TextExtractionRefusal.WORD_AMBIGUOUS_MEMBER;
            case INCONSISTENT_PACKAGE_ENTRY -> TextExtractionRefusal.WORD_INCONSISTENT_PACKAGE_ENTRY;
            case EXTERNAL_RELATIONSHIP_NOT_ALLOWED -> throw new IllegalStateException("Fill policy returned by reader");
        };
    }

    private static TextExtractionResult.Refused refused(TextExtractionRefusal reason) {
        DocumentRefusal.refuse(reason, DocumentRefusal.Stage.TEXT_EXTRACTION);
        return new TextExtractionResult.Refused(reason);
    }

    // The Markdown parser has already recorded its own refusal; recording it again would log one refusal twice.
    private static TextExtractionResult.Refused loggedByParser(TextExtractionRefusal reason) {
        return new TextExtractionResult.Refused(reason);
    }

    private static final class BoundedExtractionInput extends InputStream {
        private final InputStream source;
        private long remaining;
        private boolean ended;

        BoundedExtractionInput(TextExtractionRequest request) {
            source = request.input();
            remaining = request.limits().maximumInputBytes();
        }

        @Override
        public int read() throws IOException {
            if (ended) return -1;
            int value = source.read();
            if (value < 0) {
                ended = true;
            } else if (remaining == 0) {
                throw new InputLimit();
            } else {
                remaining--;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, buffer.length);
            if (length == 0) return 0;
            if (remaining == 0) return read();
            if (ended) return -1;
            int count = source.read(buffer, offset, (int) Math.min(remaining, length));
            if (count < 0) {
                ended = true;
            } else if (count == 0) {
                int value = read();
                if (value < 0) return -1;
                buffer[offset] = (byte) value;
                return 1;
            } else {
                remaining -= count;
            }
            return count;
        }

        static final class InputLimit extends IOException {
            private InputLimit() {}
        }
    }

    private static final class TextExtractionOutput {
        private static final int CHECK_INTERVAL = 1024;

        private final BooleanSupplier cancelled;
        private final StringBuilder text = new StringBuilder();
        private final Utf8.Counter counter;

        TextExtractionOutput(TextExtractionRequest request) {
            counter = new Utf8.Counter(request.limits().maximumOutputBytes());
            cancelled = request.cancelled();
        }

        void appendNormalized(String source) {
            for (int start = 0; start < source.length(); ) {
                checkCancelled();
                int end = start + Math.min(source.length() - start, CHECK_INTERVAL);
                if (end < source.length() && source.charAt(end - 1) == '\r' && source.charAt(end) == '\n') end++;
                append(ScalarText.normalizeLines(source.substring(start, end)));
                start = end;
            }
        }

        void append(String fragment) {
            for (int start = 0; start < fragment.length(); ) {
                checkCancelled();
                int end = Math.min(fragment.length(), start + CHECK_INTERVAL);
                Utf8.Refused refusal = counter.spend(fragment, start, end);
                if (refusal == Utf8.Refused.BYTE_LIMIT_EXCEEDED) {
                    throw new Stopped(refused(TextExtractionRefusal.OUTPUT_LIMIT));
                }
                if (refusal != null) throw new IllegalStateException("Invalid emitted surrogate");
                start = end;
            }
            text.append(fragment);
        }

        TextExtractionResult finish() {
            checkCancelled();
            if (!counter.endsOnScalar()) throw new IllegalStateException("Incomplete emitted surrogate");
            return new TextExtractionResult.Extracted(text.toString());
        }

        private void checkCancelled() {
            if (cancelled.getAsBoolean()) throw new Stopped(new TextExtractionResult.Cancelled());
        }

        // The fragment consumer cannot return a refusal to the tree walker.
        static final class Stopped extends RuntimeException {
            final TextExtractionResult result;

            private Stopped(TextExtractionResult result) {
                super(null, null, false, false);
                this.result = result;
            }
        }
    }
}
