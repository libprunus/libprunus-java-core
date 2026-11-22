package org.libprunus.document.template;

import java.util.List;

/**
 * A declared field with every place its markers occur, in document order; a field occurring twice in one place is
 * placed there twice.
 *
 * @param <P> where a marker sits in the template
 */
public sealed interface PlacedField<P> {
    String name();

    List<P> places();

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
