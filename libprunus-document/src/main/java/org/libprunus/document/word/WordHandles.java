package org.libprunus.document.word;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Identity;
import org.libprunus.document.OfficeDocumentEditing.Index;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeIdentities;
import org.libprunus.document.OfficeIdentities.Traversed;
import org.libprunus.document.word.WordTraversal.Entry;
import org.w3c.dom.Element;

// The traversal of one tree together with the handle of every node in it.
final class WordHandles {
    record Handled(Entry entry, String handle) {}

    private final Index index;
    private final List<Handled> nodes;
    private final Map<String, Handled> byHandle = new LinkedHashMap<>();
    private final Map<Element, Handled> byElement = new IdentityHashMap<>();

    private WordHandles(Index index, List<Entry> entries) {
        this.index = index;
        var handled = new ArrayList<Handled>(entries.size());
        List<Identity> identities = index.nodes();
        for (int position = 0; position < entries.size(); position++) {
            Entry entry = entries.get(position);
            var node = new Handled(entry, identities.get(position).handle());
            handled.add(node);
            byHandle.put(node.handle(), node);
            Element element = entry.element();
            if (element != null) {
                byElement.put(element, node);
                WordIdentityData.handle(element, node.handle());
            }
        }
        nodes = List.copyOf(handled);
    }

    // The first traversal of a document numbers every node; a later one must find the slots the index recorded.
    static WordHandles resolve(List<Entry> entries, Index previous) throws Rejected {
        if (previous.nodes().isEmpty()) {
            var traversed = new ArrayList<Traversed>(entries.size());
            for (Entry entry : entries)
                traversed.add(new Traversed(entry.kind().category(), entry.slot(), Optional.empty()));
            return new WordHandles(OfficeIdentities.assign(previous, traversed), entries);
        }
        var slots = new ArrayList<String>(entries.size());
        for (Entry entry : entries) slots.add(entry.slot());
        OfficeIdentities.verify(previous, slots);
        return new WordHandles(previous, entries);
    }

    // After an edit the surviving nodes carry their handle on the tree; the others are new and numbered in the
    // order the edit created them.
    static WordHandles carry(List<Entry> entries, Index previous) {
        Map<String, String> slotOfHandle = new HashMap<>();
        for (Identity identity : previous.nodes()) slotOfHandle.put(identity.handle(), identity.slot());
        Map<String, String> handleOfSlot = OfficeIdentities.slotToHandle(previous);
        var traversed = new ArrayList<Traversed>(entries.size());
        var created = new ArrayList<Entry>();
        for (Entry entry : entries) {
            Optional<String> previousSlot = previousSlot(entry, slotOfHandle, handleOfSlot);
            if (previousSlot.isEmpty()) created.add(entry);
            traversed.add(new Traversed(entry.kind().category(), entry.slot(), previousSlot));
        }
        created.sort(Comparator.comparingInt(WordHandles::sequence));
        var creationOrder = new ArrayList<String>(created.size());
        for (Entry entry : created) creationOrder.add(entry.slot());
        return new WordHandles(OfficeIdentities.assign(previous, traversed, creationOrder), entries);
    }

    private static int sequence(Entry entry) {
        Element element = entry.element();
        return element == null ? Integer.MAX_VALUE : WordIdentityData.created(element);
    }

    private static Optional<String> previousSlot(
            Entry entry, Map<String, String> slotOfHandle, Map<String, String> handleOfSlot) {
        Element element = entry.element();
        if (element == null)
            return handleOfSlot.containsKey(entry.slot()) ? Optional.of(entry.slot()) : Optional.empty();
        String handle = WordIdentityData.handle(element);
        return handle == null ? Optional.empty() : Optional.ofNullable(slotOfHandle.get(handle));
    }

    Index index() {
        return index;
    }

    List<Handled> nodes() {
        return nodes;
    }

    @Nullable
    Handled byHandle(String handle) {
        return byHandle.get(handle);
    }

    @Nullable
    Handled byElement(Element element) {
        return byElement.get(element);
    }

    @Nullable
    String handleOf(Element element) {
        Handled node = byElement.get(element);
        return node == null ? null : node.handle();
    }
}
