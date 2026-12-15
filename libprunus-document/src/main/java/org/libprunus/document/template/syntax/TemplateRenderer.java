package org.libprunus.document.template.syntax;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.template.TemplateValue;
import org.libprunus.document.template.TemplateValues;

public final class TemplateRenderer {
    private TemplateRenderer() {}

    public interface Sink {
        void unit();

        void startRepeat(int offset);

        void endRepeat();

        void literal(String text);

        void slot(int offset, ValuePosition position, TemplateValue.Scalar value);

        void repeat(ValuePosition position);
    }

    public static void expand(List<TemplateNode> nodes, TemplateValues values, Sink sink) {
        expand(nodes, values, ValuePosition.ROOT, null, sink);
    }

    private record Item(String name, ValuePosition at, TemplateValue.Scalar scalar) {}

    private static void expand(
            List<TemplateNode> nodes, TemplateValues row, ValuePosition path, @Nullable Item item, Sink sink) {
        for (var node : nodes) {
            if (node instanceof TemplateNode.Repeat repeat) {
                sink.startRepeat(repeat.offset());
            } else if (node instanceof TemplateNode.ListPrototype list) {
                for (var member : list.body()) {
                    if (member instanceof TemplateNode.Field field
                            && field.name().equals(list.name())) {
                        sink.startRepeat(field.offset());
                        break;
                    }
                }
            }
            sink.unit();
            switch (node) {
                case TemplateNode.Literal literal -> sink.literal(literal.text());
                case TemplateNode.Field field -> {
                    if (item != null && item.name.equals(field.name())) {
                        sink.slot(field.offset(), item.at, item.scalar);
                    } else {
                        sink.slot(field.offset(), path.member(field.name()), (TemplateValue.Scalar)
                                row.value(field.name()));
                    }
                }
                case TemplateNode.Repeat repeat -> {
                    var at = path.member(repeat.name());
                    var value = row.value(repeat.name());
                    if (value instanceof TemplateValue.Scalar.Hidden hidden) {
                        sink.slot(repeat.offset(), at, hidden);
                    } else {
                        sink.repeat(at);
                        var rows = ((TemplateValue.Part) value).items();
                        for (int index = 0; index < rows.size(); index++) {
                            sink.unit();
                            var entry = rows.get(index);
                            var position = at.index(index);
                            if (entry.rowState() == TemplateValues.RowState.HIDDEN) {
                                sink.slot(repeat.offset(), position, new TemplateValue.Scalar.Hidden());
                            } else expand(repeat.body(), entry, position, null, sink);
                        }
                    }
                }
                case TemplateNode.ListPrototype prototype -> {
                    var name = prototype.name();
                    var at = path.member(name);
                    var value = row.value(name);
                    if (value instanceof TemplateValue.Scalar.Hidden hidden) {
                        expand(prototype.body(), row, path, new Item(name, at, hidden), sink);
                    } else {
                        sink.repeat(at);
                        var items = ((TemplateValue.ScalarList) value).items();
                        for (int index = 0; index < items.size(); index++) {
                            sink.unit();
                            if (index > 0 && prototype.finalLine()) sink.literal("\n");
                            expand(
                                    prototype.body(),
                                    row,
                                    path,
                                    new Item(name, at.index(index), items.get(index)),
                                    sink);
                        }
                    }
                }
            }
            if (node instanceof TemplateNode.Repeat || node instanceof TemplateNode.ListPrototype) sink.endRepeat();
        }
    }
}
