package org.libprunus.document.template.mapping;

import java.util.Objects;
import org.libprunus.document.rendering.RenderIntent;
import org.libprunus.document.template.syntax.ValuePosition;

public record PositionIntent(ValuePosition position, RenderIntent intent) {
    public PositionIntent {
        Objects.requireNonNull(position);
        Objects.requireNonNull(intent);
    }
}
