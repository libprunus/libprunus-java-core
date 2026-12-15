package org.libprunus.document.archive.fixture

import java.util.function.BooleanSupplier
import org.libprunus.document.archive.ArchiveNameComparison
import org.libprunus.document.archive.ArchiveNames
import org.libprunus.document.archive.ArchiveNaming
import org.libprunus.document.archive.ExportName

final class NamingFixtures {
    static final ArchiveNameComparison EXACT = { String name -> Optional.of(name) }
    static final BooleanSupplier RUNNING = { false }

    static ArchiveNames.Budget budget(int maximumMembers = 20, long maximumCandidates = 200, BooleanSupplier cancelled = RUNNING) {
        new ArchiveNames.Budget(maximumMembers, maximumCandidates, cancelled)
    }

    static ExportName exportName(String stem, String suffix = ".txt") {
        ExportName.builder().stem(stem).suffix(suffix).build()
    }

    static ArchiveNames.Batch batch(List<String> names, ArchiveNameComparison comparison = EXACT) {
        def result = ArchiveNames.regular(names, comparison, budget(names.size(), names.size()))
        assert result instanceof ArchiveNaming.Named
        result.batch()
    }

    static List<String> texts(ArchiveNaming result) {
        assert result instanceof ArchiveNaming.Named
        result.batch().names().collect { it.text() }
    }
}
