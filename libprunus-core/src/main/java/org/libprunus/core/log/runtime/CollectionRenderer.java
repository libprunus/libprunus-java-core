package org.libprunus.core.log.runtime;

import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.RandomAccess;

/** Renders Collection values as [e1, e2, ...]; failures are bucketed into markers.
 * IndexOutOfBoundsException from a concurrently shrunk RandomAccess list is absorbed. */
final class CollectionRenderer implements TypeRenderer {

    static final CollectionRenderer INSTANCE = new CollectionRenderer();

    private CollectionRenderer() {}

    @Override
    public void render(StringBuilderWithContext context, Object value) {
        if (!context.append('[')) return;
        if (!context.enterRenderDepth()) return;
        try {
            Collection<?> collection = (Collection<?>) value;
            if (collection.isEmpty()) {
                context.append(']');
                return;
            }
            if (collection instanceof List<?> list && list instanceof RandomAccess) {
                renderRandomAccessList(context, list);
            } else {
                renderIterator(context, collection.iterator());
            }
        } catch (ConcurrentModificationException | IndexOutOfBoundsException _) {
            context.forceAppendAuditMarker(StringBuilderWithContext.CONCURRENT_MODIFICATION_MARKER);
            return;
        } catch (Throwable throwable) {
            StringBuilderWithContext.handleRenderError(context, throwable);
            return;
        } finally {
            context.exitRenderDepth();
        }
        context.append(']');
    }

    private static void renderRandomAccessList(StringBuilderWithContext context, List<?> list) {
        int size = list.size();
        if (size == 0 || !context.appendObjectTo(list.get(0))) return;
        for (int index = 1; index < size; index++) {
            if (!context.prependSeparator() || !context.appendObjectTo(list.get(index))) {
                break;
            }
        }
    }

    private static void renderIterator(StringBuilderWithContext context, Iterator<?> it) {
        if (!it.hasNext() || !context.appendObjectTo(it.next())) return;
        while (it.hasNext()) {
            if (!context.prependSeparator() || !context.appendObjectTo(it.next())) {
                break;
            }
        }
    }
}
