package org.libprunus.json.type;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.libprunus.json.LineColumn;
import org.libprunus.json.type.TypePlan.Code;
import org.libprunus.json.type.TypePlan.Issue;
import org.libprunus.json.type.TypePlan.Problems;
import org.libprunus.json.type.TypePlan.Segment;

final class ProblemRegistry {
    private static final System.Logger LOG = System.getLogger(ProblemRegistry.class.getName());

    private ProblemRegistry() {}

    static Problems project(List<Issue> issues, int perField, int perCode) {
        if (issues.isEmpty()) return new Problems(List.of(), Map.of());
        var ordered = new ArrayList<>(issues);
        ordered.sort(Comparator.comparing(
                        (Issue i) -> i.site().position().orElse(null),
                        Comparator.nullsLast(
                                Comparator.comparingLong(LineColumn::line).thenComparingLong(LineColumn::column)))
                .thenComparing(i -> i.site().path(), ProblemRegistry::compare)
                .thenComparing(Issue::rule));
        Map<Code, Long> counts = new EnumMap<>(Code.class);
        Map<List<Segment>, Integer> fields = new HashMap<>();
        Map<Code, Integer> categories = new EnumMap<>(Code.class);
        var selected = new ArrayList<Issue>();
        for (var issue : ordered) {
            counts.merge(issue.code(), 1L, Long::sum);
            if (fields.merge(issue.site().path(), 1, Integer::sum) <= perField
                    && categories.merge(issue.code(), 1, Integer::sum) <= perCode) selected.add(issue);
        }
        LOG.log(
                System.Logger.Level.DEBUG,
                "Type reading refused by {0}",
                ordered.getFirst().rule());
        return new Problems(selected, counts);
    }

    static Problems merge(List<Problems> parts, int perField, int perCode) {
        var counts = new EnumMap<Code, Long>(Code.class);
        var details = new ArrayList<Issue>();
        for (var part : parts) {
            part.counts().forEach((code, count) -> counts.merge(code, count, Long::sum));
            details.addAll(part.details());
        }
        return new Problems(project(details, perField, perCode).details(), counts);
    }

    private static int compare(List<Segment> left, List<Segment> right) {
        for (int i = 0; i < Math.min(left.size(), right.size()); i++) {
            Segment other = right.get(i);
            int difference = switch (left.get(i)) {
                case Segment.Field field ->
                    other instanceof Segment.Field that
                            ? org.libprunus.core.text.TextMeasurement.compareCodePoints(field.name(), that.name())
                            : -1;
                case Segment.Branch branch ->
                    other instanceof Segment.Branch that
                            ? org.libprunus.core.text.TextMeasurement.compareCodePoints(branch.name(), that.name())
                            : other instanceof Segment.Field ? 1 : -1;
                case Segment.Index index ->
                    other instanceof Segment.Index that
                            ? Integer.compare(index.index(), that.index())
                            : other instanceof Segment.Wildcard ? -1 : 1;
                case Segment.Wildcard ignored -> other instanceof Segment.Wildcard ? 0 : 1;
            };
            if (difference != 0) return difference;
        }
        return Integer.compare(left.size(), right.size());
    }
}
