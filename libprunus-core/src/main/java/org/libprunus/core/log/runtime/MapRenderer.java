package org.libprunus.core.log.runtime;

import java.util.ConcurrentModificationException;
import java.util.Map;

/** Renders {@link Map} values as <code>{k1=v1, k2=v2, ...}</code>; failures are bucketed into markers. */
final class MapRenderer implements TypeRenderer {

    static final MapRenderer INSTANCE = new MapRenderer();

    private MapRenderer() {}

    @Override
    public void render(StringBuilderWithContext context, Object value) {
        if (!context.append('{')) return;
        if (!context.enterRenderDepth()) return;
        try {
            Map<?, ?> map = (Map<?, ?>) value;
            if (!map.isEmpty()) {
                renderMapEntries(context, map);
            }
        } catch (ConcurrentModificationException _) {
            context.forceAppendAuditMarker(StringBuilderWithContext.CONCURRENT_MODIFICATION_MARKER);
            return;
        } catch (Throwable throwable) {
            StringBuilderWithContext.handleRenderError(context, throwable);
            return;
        } finally {
            context.exitRenderDepth();
        }
        context.append('}');
    }

    private static void renderMapEntries(StringBuilderWithContext context, Map<?, ?> map) {
        var it = map.entrySet().iterator();
        if (!it.hasNext()) return;
        Map.Entry<?, ?> entry = it.next();
        if (!context.appendObjectTo(entry.getKey())
                || !context.append('=')
                || !context.appendObjectTo(entry.getValue())) {
            return;
        }
        while (it.hasNext()) {
            if (!context.prependSeparator()) return;
            entry = it.next();
            if (!context.appendObjectTo(entry.getKey())
                    || !context.append('=')
                    || !context.appendObjectTo(entry.getValue())) {
                break;
            }
        }
    }
}
