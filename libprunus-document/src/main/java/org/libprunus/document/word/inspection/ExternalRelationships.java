package org.libprunus.document.word.inspection;

import java.util.List;

public record ExternalRelationships(List<String> types) {
    public ExternalRelationships {
        types = List.copyOf(types);
    }
}
