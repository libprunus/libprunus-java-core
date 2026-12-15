package org.libprunus.document.archive;

import static org.libprunus.document.archive.ZipRefusal.DUPLICATE_NAME;
import static org.libprunus.document.archive.ZipRefusal.INVALID_NAME;
import static org.libprunus.document.archive.ZipRefusal.MEMBER_LIMIT;
import static org.libprunus.document.archive.ZipRefusal.NAME_COMPARISON_UNPROVABLE;
import static org.libprunus.document.archive.ZipRefusal.NAME_WORK_LIMIT;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.DocumentRefusal.ArchiveStage;

public final class ArchiveNames {
    static final int MAXIMUM_SEGMENT_UTF8_BYTES = 255;

    private ArchiveNames() {}

    public static ArchiveNaming regular(List<String> originalNames, ArchiveNameComparison comparison, Budget budget) {
        return name(originalNames, comparison, budget, Naming::regular);
    }

    public static ArchiveNaming export(List<ExportName> names, ArchiveNameComparison comparison, Budget budget) {
        return name(names, comparison, budget, Naming::export);
    }

    private static <Name> ArchiveNaming name(
            List<Name> names, ArchiveNameComparison comparison, Budget budget, NamingOperation<Name> operation) {
        if (names.size() > budget.maximumNames()) {
            return refused(MEMBER_LIMIT);
        }
        Naming naming = new Naming(comparison, budget);
        try {
            for (Name name : names) {
                operation.assign(naming, name);
            }
            return naming.finish();
        } catch (ArchiveCancelled cancelled) {
            return new ArchiveNaming.Cancelled();
        } catch (NamingRefusal refusal) {
            return refused(refusal.reason);
        }
    }

    private static ArchiveNaming.Refused refused(ZipRefusal reason) {
        reason.log(ArchiveStage.NAMING);
        return new ArchiveNaming.Refused(reason);
    }

    @FunctionalInterface
    private interface NamingOperation<Name> {
        void assign(Naming naming, Name name) throws ArchiveCancelled, NamingRefusal;
    }

    public record Budget(int maximumNames, long maximumCandidates, BooleanSupplier cancelled) {
        public Budget {
            ZipLimits.requireNonnegative(maximumNames, MEMBER_LIMIT);
            ZipLimits.requireNonnegative(maximumCandidates, NAME_WORK_LIMIT);
            Objects.requireNonNull(cancelled, "cancelled");
        }
    }

    public static final class Batch {
        private final List<ArchiveName> names;

        private Batch(List<ArchiveName> names) {
            this.names = List.copyOf(names);
        }

        public List<ArchiveName> names() {
            return names;
        }
    }

    private static final class Naming {
        private final ArchiveNameComparison comparison;
        private final BooleanSupplier cancelled;
        private final List<ArchiveName> names = new ArrayList<>();
        private final Map<String, String> knownKeys = new HashMap<>();
        private final Set<String> admittedKeys = new HashSet<>();
        private @Nullable Map<ArchiveSegment.ExportSegment, Numbering> numberings;
        private long remainingCandidates;

        private Naming(ArchiveNameComparison comparison, Budget budget) {
            this.comparison = comparison;
            cancelled = budget.cancelled();
            remainingCandidates = budget.maximumCandidates();
        }

        private void regular(String originalName) throws ArchiveCancelled, NamingRefusal {
            reserveCandidate();
            String candidate = ArchiveSegment.finalSegment(originalName);
            if (candidate == null) {
                throw new NamingRefusal(INVALID_NAME);
            }
            if (!admit(candidate, null)) {
                throw new NamingRefusal(DUPLICATE_NAME);
            }
        }

        private void export(ExportName name) throws ArchiveCancelled, NamingRefusal {
            reserveCandidate();
            ArchiveSegment.ExportSegment segment = ArchiveSegment.exportSegment(name);
            if (segment == null) {
                throw new NamingRefusal(INVALID_NAME);
            }
            String candidate = segment.unnumbered();
            if (candidate == null) {
                throw new NamingRefusal(INVALID_NAME);
            }
            if (admit(candidate, null)) {
                return;
            }
            if (numberings == null) {
                numberings = new HashMap<>();
            }
            Numbering numbering = numberings.computeIfAbsent(segment, ignored -> new Numbering());
            do {
                reserveCandidate();
                candidate = segment.numbered(++numbering.lastIssued);
                if (candidate == null) {
                    throw new NamingRefusal(INVALID_NAME);
                }
            } while (!admit(candidate, numbering.keys));
        }

        private void reserveCandidate() throws ArchiveCancelled, NamingRefusal {
            ArchiveCancelled.check(cancelled);
            if (remainingCandidates == 0) {
                throw new NamingRefusal(NAME_WORK_LIMIT);
            }
            remainingCandidates--;
        }

        private boolean admit(String candidate, @Nullable Set<String> numberedKeys)
                throws NamingRefusal, ArchiveCancelled {
            ArchiveCancelled.check(cancelled);
            String key = comparison.key(candidate).orElseThrow(() -> new NamingRefusal(NAME_COMPARISON_UNPROVABLE));
            String previous = knownKeys.putIfAbsent(candidate, key);
            if ((previous != null && !previous.equals(key)) || (numberedKeys != null && !numberedKeys.add(key))) {
                throw new NamingRefusal(NAME_COMPARISON_UNPROVABLE);
            }
            if (!admittedKeys.add(key)) {
                return false;
            }
            names.add(ArchiveName.withComparisonKey(candidate, key));
            return true;
        }

        private ArchiveNaming.Named finish() throws ArchiveCancelled, NamingRefusal {
            Set<String> texts = new HashSet<>();
            Set<String> keys = new HashSet<>();
            for (ArchiveName name : names) {
                ArchiveCancelled.check(cancelled);
                if (!texts.add(name.text()) || !keys.add(name.comparisonKey())) {
                    throw new NamingRefusal(DUPLICATE_NAME);
                }
            }
            ArchiveCancelled.check(cancelled);
            return new ArchiveNaming.Named(new Batch(names));
        }
    }

    private static final class Numbering {
        private final Set<String> keys = new HashSet<>();
        private long lastIssued = 1;
    }

    private static final class NamingRefusal extends Exception {
        private final ZipRefusal reason;

        private NamingRefusal(ZipRefusal reason) {
            this.reason = reason;
        }

        @Override
        public Throwable fillInStackTrace() {
            return this;
        }
    }
}
