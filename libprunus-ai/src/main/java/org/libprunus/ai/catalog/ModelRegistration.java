package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.TEXT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.requireText;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.EndpointId;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.identity.ToolNamingRuleId;

public final class ModelRegistration {

    private final ModelIdentity identity;
    private final String displayName;
    private final EndpointId endpoint;
    private final ProtocolId protocol;
    private final String remoteModel;
    private final ToolNamingRuleId namingRule;
    private final OperationCapabilities operations;
    private final ToolOutputCapabilities toolsAndOutput;
    private final SearchCapabilities search;
    private final ReasoningCapabilities reasoning;
    private final List<ProcessingProfile> processing;
    private final Map<OperationRoute, RouteConstraints> routes;

    private ModelRegistration(Builder builder) {
        identity = require(builder.identity, "identity", DEFAULT);
        displayName = require(builder.displayName, "display name", DEFAULT);
        endpoint = require(builder.endpoint, "endpoint", DEFAULT);
        protocol = require(builder.protocol, "protocol", DEFAULT);
        remoteModel = require(builder.remoteModel, "remote model", DEFAULT);
        namingRule = require(builder.namingRule, "naming rule", DEFAULT);
        operations = require(builder.operations, "operations", DEFAULT, PLURAL);
        toolsAndOutput = require(builder.toolsAndOutput, "tools and output", DEFAULT, PLURAL);
        search = require(builder.search, "search", DEFAULT);
        reasoning = require(builder.reasoning, "reasoning", DEFAULT);
        List<ProcessingProfile> processing = require(builder.processing, "processing", DEFAULT);
        requireItemCount(processing.size(), "processing", builder.bounds.items(), ITEM_COUNT);
        this.processing = DEFAULT.copyOf(processing, "processing");
        Map<OperationRoute, RouteConstraints> routes = require(builder.routes, "routes", DEFAULT, PLURAL);
        requireItemCount(routes.size(), "routes", builder.bounds.items(), ITEM_COUNT);
        this.routes = DEFAULT.copyOf(routes, "routes");
        requireText(displayName, builder.bounds.displayNameLength(), "display name", TEXT);
        builder.bounds.requireIdentifierText(remoteModel, "remote model");
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    public ModelIdentity identity() {
        return identity;
    }

    public String displayName() {
        return displayName;
    }

    public EndpointId endpoint() {
        return endpoint;
    }

    public ProtocolId protocol() {
        return protocol;
    }

    public String remoteModel() {
        return remoteModel;
    }

    public ToolNamingRuleId namingRule() {
        return namingRule;
    }

    public OperationCapabilities operations() {
        return operations;
    }

    public ToolOutputCapabilities toolsAndOutput() {
        return toolsAndOutput;
    }

    public SearchCapabilities search() {
        return search;
    }

    public ReasoningCapabilities reasoning() {
        return reasoning;
    }

    public List<ProcessingProfile> processing() {
        return processing;
    }

    public Map<OperationRoute, RouteConstraints> routes() {
        return routes;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ModelRegistration value
                && identity.equals(value.identity)
                && displayName.equals(value.displayName)
                && endpoint.equals(value.endpoint)
                && protocol.equals(value.protocol)
                && remoteModel.equals(value.remoteModel)
                && namingRule.equals(value.namingRule)
                && operations.equals(value.operations)
                && toolsAndOutput.equals(value.toolsAndOutput)
                && search.equals(value.search)
                && reasoning.equals(value.reasoning)
                && processing.equals(value.processing)
                && routes.equals(value.routes);
    }

    @Override
    public int hashCode() {
        int hash = identity.hashCode();
        hash = 31 * hash + displayName.hashCode();
        hash = 31 * hash + endpoint.hashCode();
        hash = 31 * hash + protocol.hashCode();
        hash = 31 * hash + remoteModel.hashCode();
        hash = 31 * hash + namingRule.hashCode();
        hash = 31 * hash + operations.hashCode();
        hash = 31 * hash + toolsAndOutput.hashCode();
        hash = 31 * hash + search.hashCode();
        hash = 31 * hash + reasoning.hashCode();
        hash = 31 * hash + processing.hashCode();
        return 31 * hash + routes.hashCode();
    }

    public static final class Builder {

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable ModelIdentity identity;
        private @Nullable String displayName;
        private @Nullable EndpointId endpoint;
        private @Nullable ProtocolId protocol;
        private @Nullable String remoteModel;
        private @Nullable ToolNamingRuleId namingRule;
        private @Nullable OperationCapabilities operations;
        private @Nullable ToolOutputCapabilities toolsAndOutput;
        private @Nullable SearchCapabilities search;
        private @Nullable ReasoningCapabilities reasoning;
        private @Nullable List<ProcessingProfile> processing;
        private @Nullable Map<OperationRoute, RouteConstraints> routes;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder identity(ModelIdentity value) {
            identity = require(value, "identity", DEFAULT);
            return this;
        }

        public Builder displayName(String value) {
            displayName = require(value, "display name", DEFAULT);
            return this;
        }

        public Builder endpoint(EndpointId value) {
            endpoint = require(value, "endpoint", DEFAULT);
            return this;
        }

        public Builder protocol(ProtocolId value) {
            protocol = require(value, "protocol", DEFAULT);
            return this;
        }

        public Builder remoteModel(String value) {
            remoteModel = require(value, "remote model", DEFAULT);
            return this;
        }

        public Builder namingRule(ToolNamingRuleId value) {
            namingRule = require(value, "naming rule", DEFAULT);
            return this;
        }

        public Builder operations(OperationCapabilities value) {
            operations = require(value, "operations", DEFAULT, PLURAL);
            return this;
        }

        public Builder toolsAndOutput(ToolOutputCapabilities value) {
            toolsAndOutput = require(value, "tools and output", DEFAULT, PLURAL);
            return this;
        }

        public Builder search(SearchCapabilities value) {
            search = require(value, "search", DEFAULT);
            return this;
        }

        public Builder reasoning(ReasoningCapabilities value) {
            reasoning = require(value, "reasoning", DEFAULT);
            return this;
        }

        public Builder processing(List<ProcessingProfile> value) {
            processing = require(value, "processing", DEFAULT);
            return this;
        }

        public Builder routes(Map<OperationRoute, RouteConstraints> value) {
            routes = require(value, "routes", DEFAULT, PLURAL);
            return this;
        }

        public ModelRegistration build() {
            lifecycle.consume(DEFAULT, "model registration");
            return new ModelRegistration(this);
        }
    }
}
