package org.libprunus.ai.batch.fixture

import org.libprunus.ai.batch.BatchManifest
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.identity.BatchId

final class BatchManifestBuilder {
    private static final int LOOKUP_MEMBER_LIMIT = 8

    private final BatchManifest source
    private final int maximumMembers
    private final OperationRoute route

    private BatchManifestBuilder(BatchManifest source, int maximumMembers, OperationRoute route) {
        this.source = source
        this.maximumMembers = maximumMembers
        this.route = route
    }

    static BatchManifestBuilder forLookup(BatchManifest source, OperationRoute route) {
        new BatchManifestBuilder(source, LOOKUP_MEMBER_LIMIT, route)
    }

    static BatchManifestBuilder from(BatchManifest source) {
        def members = source.members()
        def route = source.decoding(members.first()).orElseThrow().route()
        new BatchManifestBuilder(source, members.size(), route)
    }

    BatchManifest withId(BatchId id) {
        def facts = source.members().collect { source.memberFacts(it.id()).orElseThrow() }
        new BatchManifest(id, source.digest(), facts, maximumMembers, route)
    }
}
