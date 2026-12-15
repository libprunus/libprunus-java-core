package org.libprunus.ai.cache.fixture

import static org.libprunus.ai.protocol.fixture.ProtocolTestData.PROTOCOL
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.cache.CacheBlockBytes
import org.libprunus.ai.cache.PrefixHistory.ProjectedBlock
import org.libprunus.ai.cache.encoding.FramedBytes
import org.libprunus.ai.catalog.ProtocolBlockPosition
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.schema.Strictness
import org.libprunus.core.bytes.Bytes
import org.libprunus.core.bytes.BytesBuilder
import org.libprunus.json.JsonObject

final class CacheTestData {
    static Bytes nestedPartition(String tenant, String subpartition) {
        def domain = FramedBytes.encode(utf8('model-tenant-subpartition-v1'))
        def scope = FramedBytes.encode(utf8(tenant), utf8(subpartition))
        def partition = BytesBuilder.withCapacityHint(domain.size() + scope.size())
        partition.append(domain.asReadOnlyBuffer())
        partition.append(scope.asReadOnlyBuffer())
        partition.seal()
    }

    static def projectedBlock(Map overrides = [:]) {
        def fields = [associationBytes: null, category: 'result', role: 'tool', associations: [], text: '', position: 'block', protocol: PROTOCOL, bounds: ConstructionBounds.PROFILE] + overrides
        new ProjectedBlock(utf8(fields.category), utf8(fields.role), fields.associationBytes != null ? fields.associationBytes : fields.associations.collect { utf8(it) },
            utf8(fields.text), new ProtocolBlockPosition(fields.protocol, fields.position), fields.bounds)
    }
    static CacheBlockBytes.ToolBlock toolBlock(String description, JsonObject hints) {
        CacheBlockBytes.ToolBlock.builder(ConstructionBounds.PROFILE).name('actual_name').description(description)
            .inputSchema(new JsonObject([])).strictness(Strictness.STRICT).hints(hints).build()
    }

}
