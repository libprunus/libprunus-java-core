package org.libprunus.document.archive;

import java.util.Optional;

@FunctionalInterface
public interface ArchiveNameComparison {
    Optional<String> key(String singleSegment);
}
