package org.libprunus.document.template;

import java.util.List;

/**
 * A declared field with every place its markers occur, in document order; a field occurring twice in one place is
 * placed there twice.
 *
 * @param <P> where a marker sits in the template
 */
public sealed interface PlacedField<P> {
    static <P> java.util.Optional<PlacedField<P>> mismatch(
            TemplateContract.FieldDeclaration declaration, List<PlacedField<P>> fields) {
        var names = new java.util.HashMap<String, TemplateContract.Field>();
        for (var field : declaration.fields()) {
            if (names.putIfAbsent(field.name(), field) != null) {
                throw new IllegalArgumentException("Duplicate declaration");
            }
        }
        for (var field : fields) {
            var expected = names.get(field.name());
            boolean matches = switch (field) {
                case Text<P> ignored -> expected instanceof TemplateContract.Field.Scalar;
                case ScalarList<P> ignored -> expected instanceof TemplateContract.Field.ScalarList;
                case Part<P> part -> {
                    var members = switch (expected) {
                        case TemplateContract.Field.Part declared -> declared.members();
                        case TemplateContract.Field.Conditional condition -> condition.members();
                        case null, default -> null;
                    };
                    yield members != null
                            && new java.util.HashSet<>(members)
                                    .containsAll(part.fields().stream()
                                            .map(Text::name)
                                            .toList());
                }
            };
            if (!matches) return java.util.Optional.of(field);
        }
        return java.util.Optional.empty();
    }

    String name();

    List<P> places();

    record ScalarList<P>(String name, List<P> places) implements PlacedField<P> {
        public ScalarList {
            places = List.copyOf(places);
        }
    }

    record Text<P>(String name, List<P> places) implements PlacedField<P> {
        public Text {
            places = List.copyOf(places);
        }
    }

    /**
     * A repeated part.
     *
     * @param name the part's name
     * @param places where each start marker of the part sits
     * @param fields the fields of each item, in order of first appearance
     */
    record Part<P>(String name, List<P> places, List<Text<P>> fields) implements PlacedField<P> {
        public Part {
            places = List.copyOf(places);
            fields = List.copyOf(fields);
        }
    }
}
