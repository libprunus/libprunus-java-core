package org.libprunus.document;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

public record OfficeSemanticChanges(Map<String, String> original) {
    public OfficeSemanticChanges {
        original = Collections.unmodifiableMap(new LinkedHashMap<>(original));
    }

    public static String key(String handle, String attribute) {
        return OfficeIdentities.framed(handle, attribute);
    }

    public record Change(String address, Optional<String> previous, Optional<String> current) {}

    public List<Change> sinceOpen(Map<String, String> current) {
        return window(current, 0, Integer.MAX_VALUE).changes();
    }

    public record Window(List<Change> changes, Optional<Integer> next) {}

    public Window window(Map<String, String> current, int offset, int count) {
        var addresses = new TreeSet<>(original.keySet());
        int skipped = 0;
        addresses.addAll(current.keySet());
        var changes = new ArrayList<Change>();
        for (String address : addresses) {
            var before = original.get(address);
            var after = current.get(address);
            if (!Objects.equals(before, after)) {
                if (skipped < offset) {
                    skipped++;
                    continue;
                }
                if (changes.size() >= count) {
                    return new Window(
                            List.copyOf(changes),
                            changes.isEmpty() ? Optional.empty() : Optional.of(Math.addExact(skipped, changes.size())));
                }
                changes.add(new Change(address, Optional.ofNullable(before), Optional.ofNullable(after)));
            }
        }
        return new Window(List.copyOf(changes), Optional.empty());
    }
}
