package org.libprunus.ai.protocol.fixture

import org.libprunus.ai.cache.CacheBlockBytes
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.protocol.BlockEncoding
import org.libprunus.ai.protocol.CompiledBlockProjection
import org.libprunus.ai.request.FunctionTool
import org.libprunus.ai.request.NamedValue

final class FixtureProjection implements CompiledBlockProjection {
    private final Set<String> directHints

    FixtureProjection(Set<String> directHints) {
        this.directHints = directHints
    }

    @Override
    BlockEncoding projectBinding(NamedValue value, int maximumBytes) {
        BlockEncoding.from(CacheBlockBytes.writeBinding(value, Math.min(maximumBytes, 4_096)))
    }

    @Override
    CacheBlockBytes.ToolBlock projectTool(String providerName, FunctionTool tool) {
        def annotations = tool.annotations()
        Map<String, Boolean> supplied = [
            readOnlyHint: annotations.readOnlyHint(),
            openWorldHint: annotations.openWorldHint()
        ]
        annotations.destructiveHint().ifPresent { supplied.put('destructiveHint', it) }
        annotations.idempotentHint().ifPresent { supplied.put('idempotentHint', it) }
        def direct = supplied.findAll { name, value -> directHints.contains(name) }
        def suffix = new TreeMap<>(supplied.findAll { name, value -> !directHints.contains(name) })
        String description = tool.description()
        if (!suffix.isEmpty()) {
            description += '\n{' + suffix.collect { name, value -> '"' + name + '":' + value }.join(',') + '}'
        }
        CacheBlockBytes.ToolBlock.builder(ConstructionBounds.PROFILE)
            .name(providerName).description(description).inputSchema(tool.inputSchema())
            .strictness(tool.strictness()).hints(hints(direct)).build()
    }

    private static org.libprunus.json.JsonObject hints(Map<String, Boolean> members) {
        new org.libprunus.json.JsonObject(members.collect { name, value ->
            new org.libprunus.json.JsonMember(name, (value ? org.libprunus.json.JsonBoolean.TRUE : org.libprunus.json.JsonBoolean.FALSE))
        })
    }
}
