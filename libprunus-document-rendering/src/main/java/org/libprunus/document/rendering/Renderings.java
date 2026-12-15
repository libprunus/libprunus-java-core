package org.libprunus.document.rendering;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.libprunus.json.JsonNumber;
import org.slf4j.LoggerFactory;

public final class Renderings {
    private static final RenderResolution.Resolved TEXT = new RenderResolution.Resolved(RenderKind.TEXT);
    private static final RenderResolution.Resolved MARKDOWN = new RenderResolution.Resolved(RenderKind.MARKDOWN);
    private static final RenderResolution.InvalidIntent INVALID_INTENT = new RenderResolution.InvalidIntent();

    private Renderings() {}

    public static RenderResolution resolve(ScalarKind kind, Optional<RenderIntent> intent) {
        var defaultResolution = switch (kind) {
            case MULTI_LINE_TEXT -> MARKDOWN;
            case ONE_LINE_TEXT, BOOLEAN, NUMBER, DATE, INSTANT, SCALAR_TEXT -> TEXT;
        };

        if (intent.isEmpty()) {
            return defaultResolution;
        }

        var requestedResolution = resolveIntent(intent.get());
        if (requestedResolution.kind() == RenderKind.MARKDOWN && defaultResolution.kind() != RenderKind.MARKDOWN) {
            MarkdownRefusal.SCALAR_MARKDOWN.log(MarkdownRefusal.Stage.RESOLVE);
            return INVALID_INTENT;
        }
        return requestedResolution;
    }

    public static RenderResolution resolve(ScalarKind kind, Optional<RenderIntent> intent, IntentPolicy policy) {
        return switch (policy) {
            case SCALAR_CLASSIFICATION -> resolve(kind, intent);
            case INTENT_OR_TEXT -> {
                Objects.requireNonNull(kind);
                yield resolveIntent(intent.orElse(RenderIntent.TEXT));
            }
        };
    }

    private static RenderResolution.Resolved resolveIntent(RenderIntent intent) {
        return switch (intent) {
            case TEXT -> TEXT;
            case MARKDOWN -> MARKDOWN;
        };
    }

    public record Display(Locale locale, int amountScale, ZoneId zone) {
        public Display {
            Objects.requireNonNull(locale);
            Objects.requireNonNull(zone);
        }

        public String amount(BigDecimal value, RenderingBudgets budgets) {
            if (value != null && !fitsAmount(value, budgets.valueCharacters())) {
                String reason = "Fixed-point amount exceeds the single-value character budget";
                LoggerFactory.getLogger(Display.class).debug(reason);
                throw new IllegalArgumentException(reason);
            }
            NumberFormat format = NumberFormat.getNumberInstance(locale);
            format.setMinimumFractionDigits(amountScale);
            format.setMaximumFractionDigits(amountScale);
            return format.format(value);
        }

        private boolean fitsAmount(BigDecimal value, int limit) {
            int sign = value.signum();
            int fraction = Math.max(0, amountScale);
            long available = (long) limit - (sign < 0 ? 1 : 0) - (fraction == 0 ? 0L : 1L + fraction);
            if (available < 1) return false;
            if (sign == 0) return true;

            int scale = value.scale();
            if (1L - scale > available) return false;
            long integerDigits = (long) value.precision() - scale;
            if (integerDigits != available || scale <= fraction) return integerDigits <= available;

            // Only a carry into one more integer digit can cross this boundary.
            return (long) value.setScale(fraction, RoundingMode.HALF_EVEN).precision() - fraction <= available;
        }

        public Optional<String> number(JsonNumber value, int maximumValueCharacters) {
            String token = value.literal();
            if (token.length() > maximumValueCharacters) return Optional.empty();
            int first = token.charAt(0) == '-' ? 1 : 0;
            int end = first;
            while (end < token.length() && token.charAt(end) >= '0' && token.charAt(end) <= '9') {
                end++;
            }
            boolean fraction = end < token.length() && token.charAt(end) == '.';
            NumberFormat format = NumberFormat.getNumberInstance(locale);
            DecimalFormatSymbols symbols = format instanceof DecimalFormat decimal
                    ? decimal.getDecimalFormatSymbols()
                    : DecimalFormatSymbols.getInstance(locale);
            int width = 0;
            if (format.isGroupingUsed()) {
                if (format instanceof DecimalFormat decimal) {
                    width = decimal.getGroupingSize();
                } else {
                    String probe = format.format(Long.MAX_VALUE);
                    int last = probe.lastIndexOf(symbols.getGroupingSeparator());
                    if (last >= 0) {
                        for (int i = last + 1; i < probe.length() && Character.isDigit(probe.charAt(i)); i++) {
                            width++;
                        }
                    }
                }
            }
            int groups = width > 0 ? (end - first - 1) / width : 0;
            long size = (long) token.length() + groups;
            if (size > Integer.MAX_VALUE) return Optional.empty();
            if (groups == 0 && (!fraction || symbols.getDecimalSeparator() == '.')) {
                return Optional.of(token);
            }
            StringBuilder localized = new StringBuilder((int) size);
            int next = end - groups * width;
            localized.append(token, 0, next);
            for (int i = 0; i < groups; i++) {
                localized.append(symbols.getGroupingSeparator()).append(token, next, next + width);
                next += width;
            }
            if (fraction) localized.append(symbols.getDecimalSeparator());
            localized.append(token, fraction ? end + 1 : end, token.length());
            return Optional.of(localized.toString());
        }

        public String instant(OffsetDateTime value, int fractionDigits) {
            var builder = new DateTimeFormatterBuilder().appendPattern("uuuu-MM-dd'T'HH:mm:ss");
            if (fractionDigits != 0) {
                builder.appendFraction(ChronoField.NANO_OF_SECOND, fractionDigits, fractionDigits, true);
            }
            return builder.appendOffsetId().toFormatter(locale).format(value.atZoneSameInstant(zone));
        }
    }

    public sealed interface InstantOutput {
        record Original() implements InstantOutput {}

        record Fixed(int fractionDigits) implements InstantOutput {}
    }

    public record Selection(IntentPolicy intent, Display display, InstantOutput instantOutput) {
        private static final InstantOutput ORIGINAL = new InstantOutput.Original();

        public Selection(IntentPolicy intent, Display display) {
            this(intent, display, ORIGINAL);
        }
    }

    public static RenderResolution resolve(ScalarKind kind, Optional<RenderIntent> intent, Selection selection) {
        return switch (resolve(kind, intent, selection.intent())) {
            case RenderResolution.InvalidIntent refused -> refused;
            case RenderResolution.Resolved resolved ->
                new RenderResolution.Resolved(resolved.kind(), Optional.of(selection.display()));
        };
    }

    public enum IntentPolicy {
        SCALAR_CLASSIFICATION,
        INTENT_OR_TEXT;

        public Selection using(Display display) {
            return new Selection(this, display);
        }
    }
}
