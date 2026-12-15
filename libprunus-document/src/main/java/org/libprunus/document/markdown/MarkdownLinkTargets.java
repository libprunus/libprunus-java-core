package org.libprunus.document.markdown;

import java.util.List;
import java.util.Locale;
import org.commonmark.renderer.html.DefaultUrlSanitizer;
import org.libprunus.document.link.LinkDecision;

@MarkdownInternal
public final class MarkdownLinkTargets {
    private static final List<String> SCHEMES = List.of("http", "https", "mailto", "irc", "ircs", "xmpp");
    private static final int LONGEST_SCHEME =
            SCHEMES.stream().mapToInt(String::length).max().orElseThrow();
    private static final DefaultUrlSanitizer SANITIZER = new DefaultUrlSanitizer(SCHEMES);

    private MarkdownLinkTargets() {}

    public enum RawHtml {
        LITERAL,
        OMIT
    }

    public record Policy(LinkDecision decision, RawHtml rawHtml) {
        private static final Policy DEFAULT = new Policy(LinkDecision.ALLOW, RawHtml.LITERAL);
    }

    public static final ScopedValue<Policy> POLICY = ScopedValue.newInstance();

    public static Policy policy() {
        return POLICY.orElse(Policy.DEFAULT);
    }

    public static String approved(String target) {
        if (target.isEmpty()) return target;
        return switch (policy().decision().decide(target)) {
            case ALLOW -> target;
            case LABEL_ONLY -> "";
        };
    }

    public static String sanitize(String parsedDestination) {
        for (int index = 0; index < parsedDestination.length(); index++) {
            char unit = parsedDestination.charAt(index);
            if (unit < ' ' || unit == 127) {
                return "";
            }
        }
        for (int index = 0; index < parsedDestination.length(); index++) {
            switch (parsedDestination.charAt(index)) {
                case '/', '?', '#' -> {
                    return parsedDestination;
                }
                case ':' -> {
                    if (index > LONGEST_SCHEME) {
                        return "";
                    }
                    // The stock sanitizer trims HTML whitespace before checking the scheme.
                    for (int offset = 0; offset < index; offset++) {
                        char unit = parsedDestination.charAt(offset);
                        if (unit > 127 || unit == ' ') {
                            return "";
                        }
                    }
                    String scheme = parsedDestination.substring(0, index + 1).toLowerCase(Locale.ROOT);
                    return SANITIZER.sanitizeLinkUrl(scheme).isEmpty() ? "" : parsedDestination;
                }
                default -> {}
            }
        }
        return parsedDestination;
    }
}
