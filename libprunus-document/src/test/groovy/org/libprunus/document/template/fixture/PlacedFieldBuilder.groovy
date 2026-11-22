package org.libprunus.document.template.fixture

import org.libprunus.document.template.PlacedField

class PlacedFieldBuilder {
    private String name = 'batch'
    private List places = []
    private List<PlacedField.Text> fields = []

    PlacedFieldBuilder name(String name) {
        this.name = name
        this
    }

    PlacedFieldBuilder places(List places) {
        this.places = places
        this
    }

    PlacedFieldBuilder fields(List<PlacedField.Text> fields) {
        this.fields = fields
        this
    }

    PlacedField.Part build() {
        new PlacedField.Part(name, places, fields)
    }
}
