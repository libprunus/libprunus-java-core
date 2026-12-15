package org.libprunus.document.template.mapping;

import java.util.List;
import java.util.Objects;
import org.libprunus.document.template.TemplateContract;
import org.libprunus.document.template.syntax.ValuePosition;

public record ValueConsumption(List<Use> uses) {
    public ValueConsumption {
        uses = List.copyOf(uses);
    }

    public List<TemplateContract.Use> positions() {
        return uses.stream()
                .map(use -> new TemplateContract.Use(
                        original(use.position()),
                        switch (use.purpose()) {
                            case INSERTED -> TemplateContract.Purpose.INSERTED;
                            case REPEAT_COUNT -> TemplateContract.Purpose.REPEAT_COUNT;
                            case EFFECTIVE_INTENT -> TemplateContract.Purpose.EFFECTIVE_INTENT;
                        }))
                .toList();
    }

    private static TemplateContract.Position original(ValuePosition position) {
        var components = position.components();
        if (components.isEmpty()
                || !(components.getFirst() instanceof ValuePosition.Component.Member first)
                || !first.name().startsWith("?")) return PositionFact.expose(position);
        var condition = TemplateContract.Condition.parse(first.name()).orElseThrow();
        var path = ValuePosition.ROOT;
        if (components.size() == 1 || condition.variant().isPresent()) path = path.member(condition.key());
        for (int index = 2; index < components.size(); index++) {
            path = switch (components.get(index)) {
                case ValuePosition.Component.Member member -> path.member(member.name());
                case ValuePosition.Component.Index item -> path.index(item.index());
            };
        }
        return PositionFact.expose(path);
    }

    public record Use(ValuePosition position, ValueUse purpose) {
        public Use {
            Objects.requireNonNull(position);
            Objects.requireNonNull(purpose);
        }
    }
}
