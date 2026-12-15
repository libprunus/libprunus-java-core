package org.libprunus.document.mail;

import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.apache.james.mime4j.stream.RawBody;
import org.apache.james.mime4j.util.MimeParameterMapping;
import org.jspecify.annotations.Nullable;

final class MailParameters {
    private final String family;
    private final Map<Integer, Segment> pieces = new HashMap<>();
    private @Nullable String extended;
    private @Nullable String plain;

    private record Segment(String value, boolean encoded) {
        @Override
        public String toString() {
            return "Segment";
        }
    }

    private MailParameters(String family) {
        this.family = family;
    }

    static Optional<String> select(@Nullable RawBody body, String family) {
        if (body == null) return Optional.empty();
        var parameters = new MailParameters(family);
        for (var pair : body.getParams()) {
            String value = pair.getValue();
            if (value != null) parameters.add(pair.getName().toLowerCase(Locale.ROOT), value);
        }
        return Optional.ofNullable(parameters.selected()).filter(value -> !value.isEmpty());
    }

    private void add(String name, String value) {
        if (name.equals(family)) {
            if (plain == null) plain = value;
            return;
        }
        if (!name.startsWith(family + "*")) return;
        int start = family.length() + 1;
        if (start == name.length()) {
            if (extended == null) extended = value;
            return;
        }
        boolean encoded = name.endsWith("*");
        int end = name.length() - (encoded ? 1 : 0);
        if (end == start) return;
        int index = 0;
        for (int position = start; position < end; position++) {
            int digit = name.charAt(position) - '0';
            if (digit < 0 || digit > 9 || index > (Integer.MAX_VALUE - digit) / 10) return;
            index = index * 10 + digit;
        }
        pieces.putIfAbsent(index, new Segment(value, encoded));
    }

    private @Nullable String selected() {
        var mapping = new MimeParameterMapping();
        if (extended != null) {
            mapping.addParameter(family + "*", shield(extended));
            return decoded(mapping, extended);
        }
        var first = pieces.get(0);
        if (first == null) {
            if (plain == null) return null;
            mapping.addParameter(family, plain);
            return plain.indexOf('\'') >= 0 ? plain : lossless(mapping, plain);
        }
        var literal = new StringBuilder();
        for (int index = 0; index < pieces.size(); index++) {
            var segment = pieces.get(index);
            if (segment == null) break;
            String value = segment.value();
            literal.append(value);
            if (segment.encoded()) value = shield(value);
            else if (first.encoded()) value = shield(value.replace("%", "%25"));
            mapping.addParameter(family + "*" + index + (segment.encoded() ? "*" : ""), value);
        }
        String original = literal.toString();
        if (first.encoded()) return decoded(mapping, original);
        return original.indexOf('\'') >= 0 ? original : lossless(mapping, original);
    }

    private static String shield(String value) {
        return value.replace("+", "%2B");
    }

    private String decoded(MimeParameterMapping mapping, String original) {
        int separator = original.indexOf('\'');
        if (separator <= 0 || original.indexOf('\'', separator + 1) < 0) return original;
        try {
            if (!Charset.isSupported(original.substring(0, separator))) return original;
        } catch (IllegalArgumentException invalidCharset) {
            return original;
        }
        return lossless(mapping, original);
    }

    private String lossless(MimeParameterMapping mapping, String original) {
        String decoded = mapping.get(family);
        return decoded == null || decoded.indexOf('�') >= 0 || decoded.equals(shield(original)) ? original : decoded;
    }
}
