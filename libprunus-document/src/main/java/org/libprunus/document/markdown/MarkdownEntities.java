package org.libprunus.document.markdown;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.jspecify.annotations.Nullable;

final class MarkdownEntities {
    private static final Parser PARSER = Parser.builder().build();
    private static final Map<String, String> NAMED = new ConcurrentHashMap<>();

    private @Nullable Map<String, String> numeric;

    @Nullable
    String decode(String entity) {
        if (entity.charAt(1) != '#') {
            return NAMED.computeIfAbsent(entity, MarkdownEntities::decodedLiteral);
        }
        if (numeric == null) {
            numeric = new HashMap<>();
        }
        return numeric.computeIfAbsent(entity, MarkdownEntities::decodedLiteral);
    }

    private static @Nullable String decodedLiteral(String entity) {
        var text = (Text) PARSER.parse(entity).getFirstChild().getFirstChild();
        String literal = text.getLiteral();
        return entity.equals(literal) ? null : literal;
    }
}
