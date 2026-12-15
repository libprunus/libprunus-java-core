package org.libprunus.document;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.document.OfficeDocumentEditing.Identity;
import org.libprunus.document.OfficeDocumentEditing.Index;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;

@NotApi
public final class OfficeIdentities {
    private OfficeIdentities() {}

    public enum Category {
        PARAGRAPH("p"),
        REVISION("v"),
        TABLE("t"),
        ROW("r"),
        COLUMN("c"),
        SHEET("s"),
        OBJECT("o");

        private final String tag;

        Category(String tag) {
            this.tag = tag;
        }

        String handle(long identity) {
            return tag + identity;
        }
    }

    public record Traversed(Category category, String slot, Optional<String> previousSlot) {}

    public static String framed(String... components) {
        var framed = new StringBuilder();
        for (String component : components) {
            framed.append(component.length()).append(':').append(component);
        }
        return framed.toString();
    }

    public static Index assign(Index previous, List<Traversed> traversal) {
        var creationOrder = new ArrayList<String>();
        for (Traversed node : traversal) {
            if (node.previousSlot().isEmpty()) creationOrder.add(node.slot());
        }
        return assign(previous, traversal, creationOrder);
    }

    public static Index assign(Index previous, List<Traversed> traversal, List<String> creationOrder) {
        Map<String, String> surviving = slotToHandle(previous);
        Set<String> slots = new HashSet<>();
        Map<String, Traversed> unmatched = new LinkedHashMap<>();
        for (Traversed node : traversal) {
            if (!slots.add(node.slot())) throw new IllegalArgumentException("duplicate traversed slot");
            if (node.previousSlot().isEmpty()) unmatched.put(node.slot(), node);
        }
        Map<String, String> created = new HashMap<>();
        long next = previous.nextIdentity();
        for (String slot : creationOrder) {
            Traversed node = unmatched.remove(slot);
            if (node == null) throw new IllegalArgumentException("created slot is not a new traversed slot");
            created.put(slot, node.category().handle(next++));
        }
        if (!unmatched.isEmpty()) throw new IllegalArgumentException("new traversed slot has no creation position");
        Set<String> carried = new HashSet<>();
        var nodes = new ArrayList<Identity>(traversal.size());
        for (Traversed node : traversal) {
            String handle = node.previousSlot().isPresent()
                    ? surviving.get(node.previousSlot().get())
                    : created.get(node.slot());
            if (handle == null || !carried.add(handle)) {
                throw new IllegalArgumentException("carried slot is unknown or carried twice");
            }
            nodes.add(new Identity(node.slot(), handle));
        }
        return new Index(nodes, next);
    }

    public static Map<String, String> slotToHandle(Index index) {
        var handles = new LinkedHashMap<String, String>();
        for (Identity node : index.nodes()) {
            if (handles.put(node.slot(), node.handle()) != null) {
                throw new IllegalArgumentException("duplicate slot in index");
            }
        }
        return Collections.unmodifiableMap(handles);
    }

    public static void verify(Index expected, List<String> traversedSlots) throws Rejected {
        List<Identity> nodes = expected.nodes();
        boolean same = nodes.size() == traversedSlots.size();
        for (int position = 0; same && position < nodes.size(); position++) {
            same = nodes.get(position).slot().equals(traversedSlots.get(position));
        }
        if (!same) throw new Rejected(Reason.SELF_CHECK);
    }
}
