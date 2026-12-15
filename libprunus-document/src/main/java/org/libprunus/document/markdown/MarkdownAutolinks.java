package org.libprunus.document.markdown;

import java.util.EnumSet;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownOccurrence.Placement;
import org.nibor.autolink.LinkExtractor;
import org.nibor.autolink.LinkSpan;
import org.nibor.autolink.LinkType;

final class MarkdownAutolinks {
    private static final LinkExtractor AUTOLINKS = LinkExtractor.builder()
            .linkTypes(EnumSet.of(LinkType.URL, LinkType.EMAIL, LinkType.WWW))
            .build();
    static final String ANGLE_ADDRESS = "<[A-Za-z][A-Za-z0-9+.-]{1,31}:[^\\x00-\\x20<>]*+>";
    private static final Pattern ANGLE_LINK = Pattern.compile(ANGLE_ADDRESS);

    private MarkdownAutolinks() {}

    static int firstExtensionOffset(CharSequence text) {
        for (var span : AUTOLINKS.extractSpans(text)) {
            if (span instanceof LinkSpan) {
                return span.getBeginIndex();
            }
        }
        return -1;
    }

    static int firstLinkOffset(CharSequence text) {
        var angle = ANGLE_LINK.matcher(text);
        int offset = angle.find() ? angle.start() : -1;
        int extension = firstExtensionOffset(text);
        return extension < 0 ? offset : offset < 0 ? extension : Math.min(offset, extension);
    }

    static @Nullable Placement firstAffected(CharSequence text, List<MarkdownInlineFlow.Touch> insertions) {
        Placement first = null;
        int insertion = 0;
        for (var span : AUTOLINKS.extractSpans(text)) {
            if (span instanceof LinkSpan) {
                insertion = advance(insertions, insertion, span.getBeginIndex());
                if (insertion < insertions.size()) {
                    var touch = insertions.get(insertion);
                    if (touch.range().start() < span.getEndIndex()) {
                        first = touch.placement() instanceof Placement.Parsed parsed
                                ? parsed.atLiteral(Math.max(
                                        0, span.getBeginIndex() - touch.range().start()))
                                : touch.placement();
                        break;
                    }
                }
            }
        }
        var angles = ANGLE_LINK.matcher(text);
        insertion = 0;
        while (angles.find()) {
            insertion = advance(insertions, insertion, angles.start());
            for (int candidate = insertion; candidate < insertions.size(); candidate++) {
                var touch = insertions.get(candidate);
                if (touch.range().start() >= angles.end()) {
                    break;
                }
                if (touch.origin() == MarkdownInlineFlow.Origin.INSERTED) {
                    var affected = (Placement.Input) touch.placement();
                    return first == null
                                    || first instanceof Placement.Input previous
                                            && affected.ordinal() < previous.ordinal()
                            ? affected
                            : first;
                }
            }
        }
        return first;
    }

    private static int advance(List<MarkdownInlineFlow.Touch> insertions, int insertion, int start) {
        while (insertion < insertions.size()
                && insertions.get(insertion).range().endExclusive() < start) {
            insertion++;
        }
        return insertion;
    }
}
