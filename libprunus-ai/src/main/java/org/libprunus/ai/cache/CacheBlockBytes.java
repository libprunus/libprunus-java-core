package org.libprunus.ai.cache;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.MAXIMUM_TEXT_UTF16_UNITS;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.ConstructionBounds.requireLength;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.TEXT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.requireText;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.cache.encoding.CanonicalSemantics;
import org.libprunus.ai.catalog.ToolNames;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.request.NamedValue;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.bytes.BytesBuilder;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;

@NotApi
public final class CacheBlockBytes {

    private static final BoundRefusal BYTE_LIMIT = BoundRefusal.byteLength(DEFAULT);

    private static final BoundRefusal TREE_LIMIT =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.LIMIT_EXCEEDED, "Cache JSON tree exceeds the byte budget");
    private static final BoundRefusal OUTPUT_LIMIT = BoundRefusal.withMessage(
            DEFAULT, RefusalRule.LIMIT_EXCEEDED, "Canonical cache JSON exceeds the byte budget");

    private CacheBlockBytes() {}

    public static Bytes binding(NamedValue value, int maximumBytes) {
        require(value, "cache binding", DEFAULT);
        return canonical(bindingObject(value), maximumBytes, "cache binding");
    }

    public static JsonWriteResult writeBinding(NamedValue value, int maximumBytes) {
        var object = bindingObject(value);
        if (!CanonicalSemantics.treeFits(object, maximumBytes)) {
            return new JsonWriteResult.Rejected(JsonWriteResult.Kind.BYTE_LIMIT);
        }
        return JsonWriter.canonical(object, maximumBytes, JsonOutput.bytes(maximumBytes));
    }

    private static JsonObject bindingObject(NamedValue value) {
        return new JsonObject(
                List.of(new JsonMember("name", new JsonString(value.name())), new JsonMember("value", value.value())));
    }

    public static Bytes tool(ToolBlock tool, int maximumBytes) {
        require(tool, "cache tool block", DEFAULT);
        String subject = "cache tool block";
        Bytes definition = canonical(
                new JsonObject(List.of(
                        new JsonMember("name", new JsonString(tool.name())),
                        new JsonMember("description", new JsonString(tool.description())),
                        new JsonMember("schema", tool.inputSchema()),
                        new JsonMember(
                                "strict",
                                switch (tool.strictness()) {
                                    case STRICT -> JsonBoolean.TRUE;
                                    case RELAXED -> JsonBoolean.FALSE;
                                }))),
                maximumBytes,
                subject);
        if (tool.hints().members().isEmpty()) {
            return definition;
        }
        int remaining = maximumBytes - definition.size();
        requireLength(1, subject, remaining, BYTE_LIMIT);
        Bytes hints = canonical(tool.hints(), remaining, subject);
        int size = definition.size() + hints.size();
        BytesBuilder combined = BytesBuilder.withCapacityHint(size, size);
        combined.append(definition.asReadOnlyBuffer());
        combined.append(hints.asReadOnlyBuffer());
        return combined.seal();
    }

    private static Bytes canonical(JsonValue value, int maximumBytes, String subject) {
        requireBudget(maximumBytes, subject);
        return CanonicalSemantics.encode(value, maximumBytes, subject, TREE_LIMIT, OUTPUT_LIMIT);
    }

    private static void requireBudget(int maximumBytes, String subject) {
        DEFAULT.requirePositive(maximumBytes, subject);
        if (maximumBytes > Bytes.MAXIMUM_SIZE) {
            throw DEFAULT.invalid(RefusalRule.LIMIT_EXCEEDED, subject, "Cache JSON budget exceeds byte capacity");
        }
    }

    @NotApi
    public static final class ToolBlock {

        private final String name;
        private final String description;
        private final JsonValue inputSchema;
        private final Strictness strictness;
        private final JsonObject hints;

        private ToolBlock(Builder builder) {
            name = require(builder.name, "provider tool name", DEFAULT);
            description = require(builder.description, "tool description", DEFAULT);
            inputSchema = require(builder.inputSchema, "tool input schema", DEFAULT);
            strictness = require(builder.strictness, "tool strictness", DEFAULT);
            hints = require(builder.hints, "provider tool hints", DEFAULT, PLURAL);
        }

        public static Builder builder(ConstructionBounds bounds) {
            return new Builder(requireBounds(bounds));
        }

        public String name() {
            return name;
        }

        public String description() {
            return description;
        }

        public JsonValue inputSchema() {
            return inputSchema;
        }

        public Strictness strictness() {
            return strictness;
        }

        JsonObject hints() {
            return hints;
        }

        @NotApi
        public static final class Builder {

            private final ConstructionBounds bounds;
            private final BuilderLifecycle lifecycle = new BuilderLifecycle();
            private @Nullable String name;
            private @Nullable String description;
            private @Nullable JsonValue inputSchema;
            private @Nullable Strictness strictness;
            private @Nullable JsonObject hints;

            private Builder(ConstructionBounds bounds) {
                this.bounds = bounds;
            }

            public Builder name(String value) {
                ToolNames.requireProjected(value, bounds.identifierLength());
                name = value;
                return this;
            }

            public Builder description(String value) {
                String subject = "tool description";
                requireText(require(value, subject, DEFAULT), MAXIMUM_TEXT_UTF16_UNITS, subject, TEXT);
                description = value;
                return this;
            }

            public Builder inputSchema(JsonValue value) {
                inputSchema = require(value, "tool input schema", DEFAULT);
                return this;
            }

            public Builder strictness(Strictness value) {
                strictness = require(value, "tool strictness", DEFAULT);
                return this;
            }

            public Builder hints(JsonObject value) {
                String subject = "provider tool hints";
                requireItemCount(
                        require(value, subject, DEFAULT).members().size(), subject, bounds.items(), ITEM_COUNT);
                hints = value;
                return this;
            }

            public ToolBlock build() {
                lifecycle.consume(DEFAULT, "cache tool block");
                return new ToolBlock(this);
            }
        }
    }
}
