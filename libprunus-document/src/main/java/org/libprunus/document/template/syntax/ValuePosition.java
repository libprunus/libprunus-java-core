package org.libprunus.document.template.syntax;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public record ValuePosition(List<Component> components) {
    public static final ValuePosition ROOT = new ValuePosition(List.of());

    public ValuePosition {
        components = List.copyOf(components);
    }

    public sealed interface Component {
        record Member(String name) implements Component {
            public Member {
                Objects.requireNonNull(name);
            }
        }

        record Index(int index) implements Component {
            public Index {
                if (index < 0) throw new IllegalArgumentException("Negative array index");
            }
        }
    }

    public ValuePosition member(String name) {
        return child(new Component.Member(name));
    }

    public ValuePosition index(int index) {
        return child(new Component.Index(index));
    }

    private ValuePosition child(Component component) {
        var path = new ArrayList<Component>(components.size() + 1);
        path.addAll(components);
        path.add(component);
        return new ValuePosition(path);
    }

    public String display() {
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < components.size(); index++) {
            switch (components.get(index)) {
                case Component.Member member -> {
                    if (index != 0) text.append('.');
                    text.append(member.name());
                }
                case Component.Index item ->
                    text.append('[').append(item.index()).append(']');
            }
        }
        return text.toString();
    }
}
