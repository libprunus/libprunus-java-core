package org.libprunus.document.word.structure.content;

import java.util.ArrayDeque;
import java.util.Deque;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;

public final class WordMarkers {
    private enum Context {
        PARAGRAPH,
        HYPERLINK,
        CONTROL,
        CONTROL_CONTENT,
        RUN,
        TEXT,
        UNSUPPORTED
    }

    private enum Scan {
        UNSUPPORTED_CONTAINER(Context.PARAGRAPH, Context.UNSUPPORTED),
        INLINE_CONTROL(Context.PARAGRAPH, Context.CONTROL),
        UNWALKED_CONTENT(Context.UNSUPPORTED, Context.UNSUPPORTED);

        private final Context root;
        private final Context region;

        Scan(Context root, Context region) {
            this.root = root;
            this.region = region;
        }
    }

    private WordMarkers() {}

    public static boolean inUnsupportedContainer(XmlObject paragraph) {
        return holdsMarker(paragraph, Scan.UNSUPPORTED_CONTAINER);
    }

    public static boolean inInlineControl(XmlObject paragraph) {
        return holdsMarker(paragraph, Scan.INLINE_CONTROL);
    }

    static boolean inUnwalkedContent(XmlObject element) {
        return holdsMarker(element, Scan.UNWALKED_CONTENT);
    }

    // One linear pass; text is gathered only inside a region, from its outermost start, so a marker split across
    // runs is found and no text is carried from one region to the next.
    private static boolean holdsMarker(XmlObject root, Scan scan) {
        Deque<Context> contexts = new ArrayDeque<>();
        contexts.push(scan.root);
        StringBuilder gathered = new StringBuilder();
        int regionDepth = scan.root == scan.region ? 1 : 0;
        boolean inText = false;
        boolean found = false;
        try (XmlCursor cursor = root.newCursor()) {
            while (!found && !contexts.isEmpty()) {
                XmlCursor.TokenType token = cursor.toNextToken();
                if (token.isStart()) {
                    WordElement element = WordElement.of(cursor.getName());
                    Context context = enter(contexts.getFirst(), element);
                    contexts.push(context);
                    if (regionDepth == 0 && context == scan.region) {
                        regionDepth = contexts.size();
                    }
                    inText = element.carriesText();
                } else if (token.isEnd()) {
                    if (contexts.size() == regionDepth) {
                        found = holdsUnescapedOpening(gathered);
                        regionDepth = 0;
                        gathered.setLength(0);
                    }
                    contexts.pop();
                    inText = false;
                } else if (token.isText() && inText && regionDepth > 0) {
                    gathered.append(cursor.getChars());
                }
            }
        }
        return found;
    }

    private static Context enter(Context parent, WordElement element) {
        return switch (parent) {
            case PARAGRAPH, CONTROL_CONTENT ->
                switch (element) {
                    case RUN -> Context.RUN;
                    case HYPERLINK -> Context.HYPERLINK;
                    case CONTROL -> Context.CONTROL;
                    default -> Context.UNSUPPORTED;
                };
            case HYPERLINK -> element == WordElement.RUN ? Context.RUN : Context.UNSUPPORTED;
            case CONTROL -> element == WordElement.CONTROL_CONTENT ? Context.CONTROL_CONTENT : Context.UNSUPPORTED;
            case RUN -> element == WordElement.TEXT ? Context.TEXT : Context.UNSUPPORTED;
            case TEXT, UNSUPPORTED -> Context.UNSUPPORTED;
        };
    }

    private static boolean holdsUnescapedOpening(CharSequence text) {
        for (int index = 0; index + 1 < text.length(); index++) {
            if (text.charAt(index) == '{'
                    && text.charAt(index + 1) == '{'
                    && (index == 0 || text.charAt(index - 1) != '\\')) {
                return true;
            }
        }
        return false;
    }
}
