package org.libprunus.document.markdown;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.commonmark.ext.footnotes.FootnoteDefinition;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.node.Image;
import org.commonmark.node.Node;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.Text;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownInsertions.TableOffsets;
import org.libprunus.document.markdown.MarkdownSource.SectionBound;
import org.libprunus.document.markdown.MarkdownSource.SectionCounter;
import org.libprunus.document.markdown.MarkdownSource.SectionLimit;
import org.libprunus.document.rendering.MarkdownRefusal;

@MarkdownInternal
public final class MarkdownProjection {
    private MarkdownProjection() {}

    public static Result project(Request request) {
        return switch (MarkdownParsing.parse(request.markdown(), request.parseBudget())) {
            case MarkdownParse.Refused refused -> new Result.Refused(refused.reason());
            case MarkdownParse.Parsed parsed ->
                new Projection(request, parsed.tree()).collect(parsed.tree().root());
        };
    }

    public record Request(
            String markdown, MarkdownBudget parseBudget, int maximumLinks, long maximumEncodedAddressBytes) {
        public Request {
            Objects.requireNonNull(markdown);
            Objects.requireNonNull(parseBudget);
            if (maximumLinks < 0 || maximumEncodedAddressBytes < 0) {
                throw new IllegalArgumentException("Negative link projection allowance");
            }
        }
    }

    public record Link(int start, int end, String address) {}

    public sealed interface Result {
        record Projected(List<Link> links) implements Result {
            public Projected {
                links = List.copyOf(links);
            }
        }

        record Limited(SectionLimit limit) implements Result {}

        record Refused(MarkdownRefusal reason) implements Result {}
    }

    private static final class Projection {
        private final String source;
        private final Request request;
        private final Set<FootnoteDefinition> referenced;
        private final List<Link> links = new ArrayList<>();
        private int offset;
        private int codePoints;
        private long remainingBytes;

        Projection(Request request, MarkdownTree tree) {
            this.request = request;
            source = tree.source();
            codePoints = request.markdown().length() - source.length();
            remainingBytes = request.maximumEncodedAddressBytes();
            referenced = Set.copyOf(tree.referencedDefinitions().values());
        }

        Result collect(Node root) {
            var refusal = children(root, null);
            if (refusal != null) {
                return refusal;
            }
            return request.parseBudget().cancelled()
                    ? new Result.Refused(MarkdownRefusal.CANCELLED)
                    : new Result.Projected(links);
        }

        private @Nullable Result children(Node parent, @Nullable TableOffsets table) {
            int uncertainEnd = -1;
            for (Node node = parent.getFirstChild(); node != null; node = node.getNext()) {
                if (request.parseBudget().cancelled()) {
                    return new Result.Refused(MarkdownRefusal.CANCELLED);
                }
                if (node instanceof Image
                        || node instanceof FootnoteDefinition definition && !referenced.contains(definition)) {
                    continue;
                }
                var spans = node.getSourceSpans();
                if (node instanceof Text text && spans.size() == 1) {
                    var span = translate(spans.getFirst(), table);
                    if (span != null && (span.getInputIndex() == uncertainEnd || !matches(span, text.getLiteral()))) {
                        uncertainEnd = span.getInputIndex() + span.getLength();
                    }
                } else if (node instanceof org.commonmark.node.Link link && !spans.isEmpty()) {
                    var first = translate(spans.getFirst(), table);
                    if (first == null) {
                        continue;
                    }
                    int start = first.getInputIndex();
                    int end = endOf(spans, first);
                    // Extension autolinks inherit a decoded Text subspan, unlike parser-owned link spans.
                    if (link.getFirstChild() instanceof Text text
                            && text.getNext() == null
                            && spans.equals(text.getSourceSpans())
                            && (uncertainEnd == start || spans.size() != 1 || !matches(first, text.getLiteral()))) {
                        uncertainEnd = end;
                        continue;
                    }
                    if (end > start && start >= offset && !splitsPair(start) && !splitsPair(end)) {
                        var refusal = add(start, end, link.getDestination());
                        if (refusal != null) {
                            return refusal;
                        }
                    }
                } else if (node.getFirstChild() != null) {
                    var childTable = table;
                    if (node instanceof TableCell) {
                        if (spans.size() != 1) {
                            continue;
                        }
                        childTable = new TableOffsets(source, spans.getFirst());
                    }
                    var refusal = children(node, childTable);
                    if (refusal != null) {
                        return refusal;
                    }
                }
            }
            return null;
        }

        private static @Nullable SourceSpan translate(SourceSpan span, @Nullable TableOffsets table) {
            return table == null ? span : table.original(span);
        }

        private boolean matches(SourceSpan span, String literal) {
            return span.getLength() == literal.length() && source.startsWith(literal, span.getInputIndex());
        }

        private int endOf(List<SourceSpan> spans, SourceSpan first) {
            int end = first.getInputIndex() + first.getLength();
            for (int index = 1; index < spans.size(); index++) {
                var next = spans.get(index);
                int start = next.getInputIndex();
                if (end > source.length() || start > source.length() || start < end) {
                    return -1;
                }
                if (end < start && source.charAt(end) == '\r') {
                    end++;
                }
                if (end < start && source.charAt(end) == '\n') {
                    end++;
                }
                if (end != start) {
                    return -1;
                }
                end = start + next.getLength();
            }
            return end <= source.length() ? end : -1;
        }

        private boolean splitsPair(int index) {
            return index > 0
                    && index < source.length()
                    && Character.isLowSurrogate(source.charAt(index))
                    && Character.isHighSurrogate(source.charAt(index - 1));
        }

        private @Nullable Result add(int start, int end, String destination) {
            String address = MarkdownLinkTargets.sanitize(destination);
            if (address.isEmpty()) {
                return null;
            }
            if (links.size() == request.maximumLinks()) {
                return limited(SectionCounter.LINK_RECORDS);
            }
            long bytes = encodedBytes(address);
            if (bytes > remainingBytes) {
                return limited(SectionCounter.ENCODED_LINK_ADDRESS_BYTES);
            }
            remainingBytes -= bytes;
            int from = codePoints + source.codePointCount(offset, start);
            codePoints = from + source.codePointCount(start, end);
            offset = end;
            links.add(new Link(from, codePoints, address));
            return null;
        }

        private static Result limited(SectionCounter counter) {
            return new Result.Limited(new SectionLimit(counter, SectionBound.INDIVIDUAL));
        }
    }

    private static long encodedBytes(String address) {
        long bytes = 0;
        for (int offset = 0; offset < address.length(); ) {
            int point = address.codePointAt(offset);
            offset += Character.charCount(point);
            if (point < 128
                    && (Character.isLetterOrDigit(point)
                            || ":/?#@!$&'()*+,;=-._~".indexOf(point) >= 0
                            || point == '%'
                                    && offset + 1 < address.length()
                                    && hex(address.charAt(offset))
                                    && hex(address.charAt(offset + 1)))) {
                bytes++;
            } else if (point < 128 || point >= Character.MIN_SURROGATE && point <= Character.MAX_SURROGATE) {
                bytes += 3;
            } else if (point < 2048) {
                bytes += 6;
            } else {
                bytes += Character.isBmpCodePoint(point) ? 9 : 12;
            }
        }
        return bytes;
    }

    private static boolean hex(char unit) {
        return unit >= '0' && unit <= '9' || unit >= 'a' && unit <= 'f' || unit >= 'A' && unit <= 'F';
    }
}
