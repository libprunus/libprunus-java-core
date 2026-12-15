package org.libprunus.buildguard.wiring;

import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.InputNode;
import org.libprunus.buildguard.source.InputView;

final class NodeListInputView implements InputView {
    private final InputKind kind;
    private final Supplier<Set<String>> capabilities;
    private final List<InputNode> nodes;
    private final Function<Class<?>, Object> views;

    NodeListInputView(
            InputKind kind,
            Supplier<Set<String>> capabilities,
            List<? extends InputNode> nodes,
            Function<Class<?>, Object> views) {
        this.kind = kind;
        this.capabilities = capabilities;
        this.nodes = List.copyOf(nodes);
        this.views = views;
    }

    @Override
    public InputKind kind() {
        return kind;
    }

    @Override
    public Set<String> capabilities() {
        return capabilities.get();
    }

    @Override
    public Iterable<InputNode> nodes() {
        return nodes;
    }

    @Override
    public <T> T view(Class<T> type) {
        return type.cast(views.apply(type));
    }
}
