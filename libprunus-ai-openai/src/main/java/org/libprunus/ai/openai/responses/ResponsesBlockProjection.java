package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.bool;
import static org.libprunus.ai.openai.responses.ResponsesJson.encode;
import static org.libprunus.ai.openai.responses.ResponsesJson.field;
import static org.libprunus.ai.openai.responses.ResponsesJson.object;
import static org.libprunus.ai.openai.responses.ResponsesJson.text;

import java.util.ArrayList;
import org.libprunus.ai.cache.CacheBlockBytes;
import org.libprunus.ai.cache.CacheBlockBytes.ToolBlock;
import org.libprunus.ai.catalog.ToolNames;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.protocol.BlockEncoding;
import org.libprunus.ai.protocol.CompiledBlockProjection;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.NamedValue;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;

final class ResponsesBlockProjection implements CompiledBlockProjection {
    static final int TOOL_NAME_LIMIT = 64;
    private final int byteLimit;

    ResponsesBlockProjection(int byteLimit) {
        this.byteLimit = byteLimit;
    }

    @Override
    public BlockEncoding projectBinding(NamedValue value, int maximumBytes) {
        return BlockEncoding.from(CacheBlockBytes.writeBinding(value, Math.min(maximumBytes, byteLimit)));
    }

    @Override
    public ToolBlock projectTool(String providerName, FunctionTool tool) {
        ToolNames.requireProjected(providerName, TOOL_NAME_LIMIT);
        var projection = tool.inputRoot().isPresent()
                ? ResponsesTypedSchema.project(tool, byteLimit)
                : ResponsesFunctionSchema.project(tool.inputSchema(), tool.strictness(), byteLimit);
        var annotations = tool.annotations();
        var fields = new ArrayList<JsonMember>(4);
        fields.add(new JsonMember("readOnlyHint", bool(annotations.readOnlyHint())));
        fields.add(new JsonMember("openWorldHint", bool(annotations.openWorldHint())));
        annotations.destructiveHint().ifPresent(value -> fields.add(new JsonMember("destructiveHint", bool(value))));
        annotations.idempotentHint().ifPresent(value -> fields.add(new JsonMember("idempotentHint", bool(value))));
        return ToolBlock.builder(ConstructionBounds.PROFILE)
                .name(providerName)
                .description(tool.description() + "\n" + text(encode(new JsonObject(fields), byteLimit)))
                .inputSchema(projection.schema())
                .strictness(projection.strictness())
                .hints(object())
                .build();
    }

    static JsonObject function(ToolBlock block) {
        return object(
                field("type", "function"),
                field("name", block.name()),
                field("description", block.description()),
                new JsonMember("parameters", block.inputSchema()),
                new JsonMember(
                        "strict",
                        switch (block.strictness()) {
                            case STRICT -> bool(true);
                            case RELAXED -> bool(false);
                        }));
    }
}
