package org.libprunus.ai.cost;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

final class CompiledSchedule {

    private final CompiledTerms independent;
    private final @Nullable ContextRule context;
    private final Map<ContextBand, CompiledTerms> bands;
    private final List<Threshold> thresholds;

    CompiledSchedule(PriceSchedule schedule) {
        independent = CompiledTerms.compile(schedule.independent());
        context = schedule.context().orElse(null);
        Map<ContextBand, CompiledTerms> compiledBands = new HashMap<>();
        schedule.bands().forEach((band, terms) -> compiledBands.put(band, CompiledTerms.compile(terms)));
        bands = Map.copyOf(compiledBands);
        thresholds = context == null
                ? List.of()
                : context.thresholds().stream()
                        .map(threshold -> new Threshold(
                                threshold.maximumInclusive(), Objects.requireNonNull(bands.get(threshold.band()))))
                        .toList();
    }

    CompiledTerms independent() {
        return independent;
    }

    @Nullable
    ContextRule context() {
        return context;
    }

    @Nullable
    CompiledTerms band(ContextBand band) {
        return bands.get(band);
    }

    @Nullable
    CompiledTerms band(BigInteger quantity) {
        int first = 0;
        int limit = thresholds.size();
        while (first < limit) {
            int middle = first + (limit - first) / 2;
            if (thresholds.get(middle).maximumInclusive().compareTo(quantity) < 0) {
                first = middle + 1;
            } else {
                limit = middle;
            }
        }
        return first == thresholds.size() ? null : thresholds.get(first).terms();
    }

    private record Threshold(BigInteger maximumInclusive, CompiledTerms terms) {}
}
