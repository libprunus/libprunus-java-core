package org.libprunus.ai.cache;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.CacheBoundary;
import org.libprunus.ai.catalog.ProtocolBlockPosition;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;

final class PrefixHistory {

    private PrefixHistory() {}

    static int firstDifference(List<ProjectedBlock> previous, List<ProjectedBlock> current) {
        var original = previous.iterator();
        var supplied = current.iterator();
        int count = 0;
        while (original.hasNext() && supplied.hasNext() && original.next().equals(supplied.next())) {
            count++;
        }
        return count;
    }

    static List<ProtocolBlockPosition> legalPositions(List<ProjectedBlock> blocks, BoundaryCandidates candidates) {
        int[] cutoffs = candidates.cutoffs().values().stream()
                .mapToInt(Integer::intValue)
                .sorted()
                .toArray();
        Set<ProtocolBlockPosition> positions = new LinkedHashSet<>(cutoffs.length);
        var projected = blocks.iterator();
        int consumed = 0;
        @Nullable ProtocolBlockPosition eligible = null;
        for (int cutoff : cutoffs) {
            while (consumed < cutoff && projected.hasNext()) {
                ProtocolBlockPosition position = projected.next().position();
                if (candidates.legalPositions().contains(position)) {
                    eligible = position;
                }
                consumed++;
            }
            if (eligible != null) {
                positions.add(eligible);
            }
        }
        return List.copyOf(positions);
    }

    static final class ProjectedBlock {

        private final Bytes category;
        private final Bytes role;
        private final List<Bytes> associationIds;
        private final Bytes bytes;
        private final ProtocolBlockPosition position;

        ProjectedBlock(
                Bytes category,
                Bytes role,
                List<Bytes> associationIds,
                Bytes bytes,
                ProtocolBlockPosition position,
                ConstructionBounds bounds) {
            requireBounds(bounds);
            require(category, "cache block category", DEFAULT);
            require(role, "cache block role", DEFAULT);
            String subject = "cache association identities";
            requireItemCount(
                    require(associationIds, subject, DEFAULT, PLURAL).size(), subject, bounds.items(), ITEM_COUNT);
            this.associationIds = DEFAULT.copyOf(associationIds, subject);
            this.bytes = require(bytes, "cache block bytes", DEFAULT, PLURAL);
            this.position = require(position, "cache block position", DEFAULT);
            this.category = category;
            this.role = role;
        }

        Bytes category() {
            return category;
        }

        Bytes role() {
            return role;
        }

        List<Bytes> associationIds() {
            return associationIds;
        }

        Bytes bytes() {
            return bytes;
        }

        ProtocolBlockPosition position() {
            return position;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof ProjectedBlock value
                    && category.equals(value.category)
                    && role.equals(value.role)
                    && associationIds.equals(value.associationIds)
                    && bytes.equals(value.bytes)
                    && position.equals(value.position);
        }

        @Override
        public int hashCode() {
            int hash = 31 * category.hashCode() + role.hashCode();
            hash = 31 * hash + associationIds.hashCode();
            hash = 31 * hash + bytes.hashCode();
            return 31 * hash + position.hashCode();
        }
    }

    static final class BoundaryCandidates {

        private final Map<CacheBoundary, Integer> cutoffs;
        private final Set<ProtocolBlockPosition> legalPositions;

        BoundaryCandidates(
                Map<CacheBoundary, Integer> cutoffs,
                Set<ProtocolBlockPosition> legalPositions,
                ConstructionBounds bounds) {
            requireBounds(bounds);
            String positionsSubject = "legal cache positions";
            requireItemCount(
                    require(legalPositions, positionsSubject, DEFAULT, PLURAL).size(),
                    positionsSubject,
                    bounds.items(),
                    ITEM_COUNT);
            String subject = "cache boundary cutoffs";
            requireItemCount(
                    require(cutoffs, subject, DEFAULT, PLURAL).size(),
                    subject,
                    CacheBoundary.values().length,
                    ITEM_COUNT);
            Map<CacheBoundary, Integer> checked = new EnumMap<>(CacheBoundary.class);
            for (Map.Entry<?, ?> entry : cutoffs.entrySet()) {
                if (!(entry.getKey() instanceof CacheBoundary boundary)
                        || !(entry.getValue() instanceof Integer cutoff)) {
                    throw DEFAULT.invalid(
                            RefusalRule.CONSTRAINT,
                            subject,
                            "Cache boundary cutoffs require a boundary and an integer");
                }
                DEFAULT.requireNonnegative(cutoff, "cache boundary cutoff");
                checked.put(boundary, cutoff);
            }
            this.cutoffs = Collections.unmodifiableMap(checked);
            this.legalPositions = DEFAULT.copyOf(legalPositions, positionsSubject);
        }

        Map<CacheBoundary, Integer> cutoffs() {
            return cutoffs;
        }

        Set<ProtocolBlockPosition> legalPositions() {
            return legalPositions;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof BoundaryCandidates value
                    && cutoffs.equals(value.cutoffs)
                    && legalPositions.equals(value.legalPositions);
        }

        @Override
        public int hashCode() {
            return 31 * cutoffs.hashCode() + legalPositions.hashCode();
        }
    }
}
