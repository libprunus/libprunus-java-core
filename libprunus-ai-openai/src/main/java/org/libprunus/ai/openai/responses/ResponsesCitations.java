package org.libprunus.ai.openai.responses;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.outcome.AnswerCitation;
import org.libprunus.ai.outcome.AnswerContentIdentity;
import org.libprunus.ai.outcome.CitationSpan;
import org.libprunus.ai.outcome.CitationTitle;
import org.libprunus.ai.outcome.ReportedCitationOffsets;
import org.libprunus.ai.outcome.ReportedUrl;
import org.libprunus.ai.outcome.SearchCitation;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.text.Utf8;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonCursor;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonStringSpan;
import org.libprunus.json.JsonToken;
import org.libprunus.json.JsonValue;

final class ResponsesCitations {
    private enum AnnotationKind {
        URL("url_citation"),
        UNKNOWN;

        private static final Map<String, AnnotationKind> BY_SPELLING =
                ResponsesWireKinds.index(values(), kind -> kind.spelling);
        private final @Nullable String spelling;

        AnnotationKind(String spelling) {
            this.spelling = spelling;
        }

        AnnotationKind() {
            spelling = null;
        }

        static AnnotationKind of(@Nullable String spelling) {
            return spelling == null ? UNKNOWN : BY_SPELLING.getOrDefault(spelling, UNKNOWN);
        }
    }

    enum Unit {
        CODE_POINTS,
        UTF16,
        UNVERIFIED
    }

    record Annotation(ReportedUrl.Value url, Optional<CitationTitle> title, Optional<ReportedCitationOffsets> offsets) {
        @Override
        public String toString() {
            return "Responses citation";
        }
    }

    private record Field(String text, JsonStringSpan span) {}

    private record Endpoint(int charOffset, int codePointIndex, long byteOffset) {}

    private record Located(Annotation annotation, Endpoint start, Endpoint end) {}

    private record Decoded(Annotation annotation, int firstCodePoint, int lastCodePoint) {}

    private final AnswerContentIdentity content;
    private final String source;
    private final List<Annotation> annotations;

    ResponsesCitations(AnswerContentIdentity content, String source, JsonArray annotations) {
        this.content = content;
        this.source = source;
        var parsed = new ArrayList<Annotation>();
        for (var entry : annotations.elements()) {
            String url = switch (AnnotationKind.of(string(entry, "type"))) {
                case URL -> string(entry, "url");
                case UNKNOWN -> null;
            };
            if (url == null || url.isBlank()) {
                continue;
            }
            var title = Optional.ofNullable(string(entry, "title")).map(CitationTitle::new);
            var start = index(member(entry, "start_index"));
            var end = index(member(entry, "end_index"));
            parsed.add(new Annotation(
                    new ReportedUrl.Value(url),
                    title,
                    start.isEmpty() || end.isEmpty()
                            ? Optional.empty()
                            : Optional.of(ReportedCitationOffsets.builder()
                                    .start(start.getAsInt())
                                    .end(end.getAsInt())
                                    .build())));
        }
        this.annotations = List.copyOf(parsed);
    }

    private static OptionalInt index(@Nullable JsonValue value) {
        if (!(value instanceof JsonNumber number)) {
            return OptionalInt.empty();
        }
        String literal = number.literal();
        boolean negative = literal.charAt(0) == '-';
        long limit = negative ? -(long) Integer.MIN_VALUE : Integer.MAX_VALUE;
        long result = 0;
        for (int pos = negative ? 1 : 0; pos < literal.length(); pos++) {
            int digit = literal.charAt(pos) - '0';
            result = result * 10 + digit;
            if (digit < 0 || digit > 9 || result > limit) {
                return OptionalInt.empty();
            }
        }
        return OptionalInt.of((int) (negative ? -result : result));
    }

    List<AnswerCitation> project(
            Optional<String> selectedField,
            Unit unit,
            Predicate<ReportedUrl.Value> destination,
            JsonRecordReader reader) {
        int extent = switch (unit) {
            case CODE_POINTS -> source.codePointCount(0, source.length());
            case UTF16 -> source.length();
            case UNVERIFIED -> 0;
        };
        Field field = null;
        if (selectedField.isPresent()
                && annotations.stream()
                        .anyMatch(annotation -> annotation
                                .offsets()
                                .filter(range -> displayable(range, extent))
                                .isPresent())) {
            var selected = reader.read(
                    Bytes.copyOf(source.getBytes(UTF_8)), cursor -> field(cursor, selectedField.orElseThrow()));
            if (selected instanceof JsonRecordReader.Result.Accepted<Optional<Field>> accepted) {
                field = accepted.value().orElse(null);
            }
        }
        var sorted = annotations.stream()
                .filter(annotation -> annotation.offsets().isPresent())
                .map(annotation -> annotation.offsets().orElseThrow())
                .filter(range -> displayable(range, extent))
                .sorted(Comparator.comparingInt(ReportedCitationOffsets::start))
                .toList();
        var overlapping = new HashSet<ReportedCitationOffsets>();
        ReportedCitationOffsets furthest = null;
        for (var range : sorted) {
            if (furthest != null && range.start() < furthest.end()) {
                overlapping.add(range);
                overlapping.add(furthest);
            }
            if (furthest == null || furthest.end() < range.end()) {
                furthest = range;
            }
        }
        var candidates = new ArrayList<Annotation>();
        var endpoints = new TreeSet<Integer>();
        if (unit != Unit.UNVERIFIED && (selectedField.isEmpty() || field != null)) {
            for (var annotation : annotations) {
                var range = annotation.offsets().orElse(null);
                if (range != null && displayable(range, extent) && !overlapping.contains(range)) {
                    candidates.add(annotation);
                    endpoints.add(range.start());
                    endpoints.add(range.end());
                }
            }
        }
        var spans = spans(candidates, endpoints, unit, field);
        var citations = new ArrayList<AnswerCitation>();
        for (var annotation : annotations) {
            var citation = new SearchCitation(
                    annotation.url(),
                    annotation.title(),
                    destination.test(annotation.url()),
                    Optional.ofNullable(spans.get(annotation)));
            citations.add(new AnswerCitation(content, annotation.offsets(), citation));
        }
        return List.copyOf(citations);
    }

    private static boolean displayable(ReportedCitationOffsets range, int extent) {
        return range.start() >= 0 && range.start() < range.end() && range.end() <= extent;
    }

    private static Optional<Field> field(JsonCursor cursor, String name) {
        if (!cursor.next() || cursor.token() != JsonToken.START_OBJECT) {
            return Optional.empty();
        }
        while (cursor.next() && cursor.token() == JsonToken.MEMBER_NAME) {
            boolean matches = name.equals(cursor.text());
            if (!cursor.next()) {
                return Optional.empty();
            }
            if (matches && cursor.token() == JsonToken.STRING) {
                return Optional.of(new Field(cursor.text(), Objects.requireNonNull(cursor.stringSpan())));
            }
            if (!cursor.skipValue()) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private Map<Annotation, CitationSpan> spans(
            List<Annotation> candidates, SortedSet<Integer> endpoints, Unit unit, @Nullable Field field) {
        var spans = new IdentityHashMap<Annotation, CitationSpan>();
        if (candidates.isEmpty()) {
            return spans;
        }
        var sourcePoints = walk(source, endpoints, unit, field != null);
        var located = new ArrayList<Located>();
        if (field == null) {
            for (var annotation : candidates) {
                var range = annotation.offsets().orElseThrow();
                var start = sourcePoints.get(range.start());
                var end = sourcePoints.get(range.end());
                if (start != null && end != null) {
                    located.add(new Located(annotation, start, end));
                }
            }
            mark(source, located, spans);
            return spans;
        }
        var decodedByByte = new HashMap<Long, OptionalLong>();
        var decoded = new ArrayList<Decoded>();
        var codePoints = new TreeSet<Integer>();
        var fieldSpan = field.span();
        for (var annotation : candidates) {
            var range = annotation.offsets().orElseThrow();
            var start = sourcePoints.get(range.start());
            var end = sourcePoints.get(range.end());
            if (start == null
                    || end == null
                    || start.byteOffset() <= fieldSpan.sourceStart()
                    || end.byteOffset() >= fieldSpan.sourceEnd()) {
                continue;
            }
            var first = decodedByByte.computeIfAbsent(start.byteOffset(), fieldSpan::decodedCodePointAt);
            var last = decodedByByte.computeIfAbsent(end.byteOffset(), fieldSpan::decodedCodePointAt);
            if (first.isPresent() && last.isPresent()) {
                int firstCodePoint = Math.toIntExact(first.getAsLong());
                int lastCodePoint = Math.toIntExact(last.getAsLong());
                decoded.add(new Decoded(annotation, firstCodePoint, lastCodePoint));
                codePoints.add(firstCodePoint);
                codePoints.add(lastCodePoint);
            }
        }
        var targetPoints = walk(field.text(), codePoints, Unit.CODE_POINTS, false);
        for (var entry : decoded) {
            located.add(new Located(
                    entry.annotation(),
                    Objects.requireNonNull(targetPoints.get(entry.firstCodePoint())),
                    Objects.requireNonNull(targetPoints.get(entry.lastCodePoint()))));
        }
        mark(field.text(), located, spans);
        return spans;
    }

    private static void mark(String target, List<Located> located, Map<Annotation, CitationSpan> spans) {
        for (var entry : located) {
            int start = entry.start().charOffset();
            int end = entry.end().charOffset();
            String suffix = "](" + entry.annotation().url().text() + "))";
            int labelEnd = end - suffix.length();
            if (target.startsWith("([", start)
                    && labelEnd > start + 2
                    && target.startsWith(suffix, labelEnd)
                    && target.indexOf(']', start + 2) == labelEnd) {
                spans.put(
                        entry.annotation(),
                        CitationSpan.builder()
                                .start(entry.start().codePointIndex())
                                .endExclusive(entry.end().codePointIndex())
                                .build());
            }
        }
    }

    private static Map<Integer, Endpoint> walk(String text, SortedSet<Integer> offsets, Unit unit, boolean withBytes) {
        var points = new HashMap<Integer, Endpoint>();
        int index = 0;
        int codePoints = 0;
        long bytes = 0;
        for (int offset : offsets) {
            while (index < text.length() && (unit == Unit.CODE_POINTS ? codePoints < offset : index < offset)) {
                int point = text.codePointAt(index);
                if (withBytes) {
                    bytes += Utf8.width(point);
                }
                index += Character.charCount(point);
                codePoints++;
            }
            boolean reached = unit == Unit.CODE_POINTS
                    || index == offset && (index == text.length() || !Character.isLowSurrogate(text.charAt(index)));
            if (reached) {
                points.put(offset, new Endpoint(index, codePoints, bytes));
            }
        }
        return points;
    }
}
