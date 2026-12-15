package org.libprunus.file;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Path;
import java.util.Objects;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.exc.JacksonIOException;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.core.json.JsonFactory;

public final class JsonFileDetector implements StreamingFileContentDetector {
    public JsonFileDetector() {}

    @Override
    public FileInspectionResult inspect(Path file, FileInspectionBudget budget) throws IOException {
        try (FileInspectionInput input = new FileInspectionInput(file, budget)) {
            return inspectDocument(input.documentStream(), budget);
        }
    }

    @Override
    public FileInspectionResult inspect(InputStream content, FileInspectionBudget budget) throws IOException {
        return inspectDocument(documentStream(content, budget), budget);
    }

    private FileInspectionResult inspectDocument(InputStream content, FileInspectionBudget budget) throws IOException {
        long bytes = budget.maximumExpandedBytes();
        JsonFactory factory = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(budget.jsonMaximumDepth())
                        .maxNumberLength((int) Math.min(bytes, budget.jsonMaximumNumberLength()))
                        .maxStringLength((int) Math.min(bytes, budget.jsonMaximumStringLength()))
                        .maxNameLength((int) Math.min(bytes, budget.jsonMaximumNameLength()))
                        .maxDocumentLength(bytes)
                        .maxTokenCount(bytes)
                        .build())
                .build();
        try (Reader reader = TextFileDetector.utf8Reader(content);
                JsonParser parser = factory.createParser(ObjectReadContext.empty(), reader)) {
            int depth = 0;
            RootState state = RootState.EXPECT_VALUE;
            for (JsonToken token = parser.nextToken(); token != null; token = parser.nextToken()) {
                if (state == RootState.COMPLETE) return FileInspectionResult.MISMATCH;
                parser.finishToken();
                switch (token) {
                    case START_ARRAY, START_OBJECT -> {
                        depth++;
                        state = RootState.IN_VALUE;
                    }
                    case END_ARRAY, END_OBJECT -> {
                        if (--depth == 0) state = RootState.COMPLETE;
                    }
                    case NOT_AVAILABLE,
                            PROPERTY_NAME,
                            VALUE_EMBEDDED_OBJECT,
                            VALUE_STRING,
                            VALUE_NUMBER_INT,
                            VALUE_NUMBER_FLOAT,
                            VALUE_TRUE,
                            VALUE_FALSE,
                            VALUE_NULL -> {
                        if (depth == 0) state = RootState.COMPLETE;
                    }
                }
            }
            return state == RootState.COMPLETE ? FileInspectionResult.MATCH : FileInspectionResult.MISMATCH;
        } catch (StreamConstraintsException complex) {
            throw FileInspectionBudget.complexityExceeded();
        } catch (JacksonIOException failure) {
            IOException cause = failure.getCause();
            if (cause instanceof CharacterCodingException || cause instanceof TextFileDetector.InvalidText) {
                return FileInspectionResult.MISMATCH;
            }
            throw cause;
        } catch (CharacterCodingException | TextFileDetector.InvalidText | JacksonException malformed) {
            return FileInspectionResult.MISMATCH;
        }
    }

    private static InputStream documentStream(InputStream source, FileInspectionBudget budget) {
        return new InputStream() {
            private final byte[] single = new byte[1];

            @Override
            public int read() throws IOException {
                return read(single, 0, 1) < 0 ? -1 : single[0] & 255;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                Objects.checkFromIndexSize(offset, length, bytes.length);
                if (length == 0) return 0;
                long remaining = budget.remainingExpandedBytes();
                if (remaining == 0) {
                    // An unknown stream needs one physical EOF probe; this byte is never decoded or charged.
                    if (source.read() < 0) return -1;
                    throw FileInspectionBudget.expansionExceeded();
                }
                int read = source.read(bytes, offset, (int) Math.min(length, remaining));
                if (read > 0) budget.consumeExpandedBytes(read);
                return read;
            }
        };
    }

    private enum RootState {
        EXPECT_VALUE,
        IN_VALUE,
        COMPLETE
    }
}
