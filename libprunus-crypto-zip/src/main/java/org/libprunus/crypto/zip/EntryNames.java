package org.libprunus.crypto.zip;

import static org.libprunus.crypto.zip.ZipWriteRefusal.Operation.ADD;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;

final class EntryNames {
    private final @Nullable Set<String> admitted;
    private final boolean forbidControlCharacters;
    private final boolean forbidDotSegments;

    EntryNames(Set<ZipWriterRule> rules) {
        admitted = rules.contains(ZipWriterRule.UNIQUE_ENTRY_NAMES) ? new HashSet<>() : null;
        forbidControlCharacters = rules.contains(ZipWriterRule.NO_CONTROL_CHARACTERS);
        forbidDotSegments = rules.contains(ZipWriterRule.NO_DOT_SEGMENTS);
    }

    byte[] admit(String name) {
        ZipEntryName.Refusal refusal = ZipEntryName.check(name, forbidControlCharacters, forbidDotSegments);
        if (refusal != null) {
            throw refusal.exception();
        }
        if (admitted != null && !admitted.add(name)) {
            throw ZipWriteRefusal.exception(
                    ZipWriterRule.UNIQUE_ENTRY_NAMES, ADD, "Not a valid entry name: it duplicates an earlier entry");
        }
        return name.getBytes(StandardCharsets.UTF_8);
    }
}
