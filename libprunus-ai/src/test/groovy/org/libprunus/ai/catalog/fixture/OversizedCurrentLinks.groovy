package org.libprunus.ai.catalog.fixture

import org.libprunus.ai.identity.ModelIdentity
import org.libprunus.ai.identity.ModelKey

final class OversizedCurrentLinks extends AbstractMap<ModelKey, ModelIdentity> {
    private final int itemCount

    OversizedCurrentLinks(int itemCount) {
        this.itemCount = itemCount
    }

    @Override
    int size() {
        itemCount
    }

    @Override
    Set<Map.Entry<ModelKey, ModelIdentity>> entrySet() {
        throw new AssertionError('Catalog scanned an oversized current index')
    }
}
