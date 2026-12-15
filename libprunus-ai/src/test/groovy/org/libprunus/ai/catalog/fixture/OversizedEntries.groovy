package org.libprunus.ai.catalog.fixture

import org.libprunus.ai.catalog.ModelCatalog

final class OversizedEntries extends AbstractList<ModelCatalog.Entry> {
    private final int itemCount

    OversizedEntries(int itemCount) {
        this.itemCount = itemCount
    }

    @Override
    int size() {
        itemCount
    }

    @Override
    ModelCatalog.Entry get(int index) {
        throw new AssertionError('Catalog scanned an oversized description list')
    }
}
