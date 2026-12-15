package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.ModelKey;
import org.libprunus.ai.identity.ToolNamingRuleId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

public final class ModelCatalog {

    private final List<ModelKey> models;
    private final Map<ModelKey, ModelDescription> current;
    private final Map<ModelIdentity, ModelDescription> originals;
    private final ToolNameLimits namingLimits;

    private ModelCatalog(
            Map<ModelKey, ModelIdentity> currentLinks,
            List<Entry> descriptions,
            ConstructionBounds bounds,
            ToolNameLimits namingLimits) {
        int currentCount =
                require(currentLinks, "current model links", DEFAULT, PLURAL).size();
        requireItemCount(currentCount, "current model links", bounds.items(), ITEM_COUNT);
        int originalCount =
                require(descriptions, "original descriptions", DEFAULT, PLURAL).size();
        requireItemCount(originalCount, "original descriptions", bounds.items(), ITEM_COUNT);
        this.namingLimits = require(namingLimits, "compiled tool name limits", DEFAULT, PLURAL);

        Map<ModelIdentity, ModelDescription> originals = HashMap.newHashMap(originalCount);
        int remainingOriginals = bounds.items();
        for (Entry entry : descriptions) {
            requireItemCount(1, "original descriptions", remainingOriginals, ITEM_COUNT);
            remainingOriginals--;
            require(entry, "original description", DEFAULT);
            ModelRegistration registration = entry.registration();
            DestinationBinding.requireDestination(registration.endpoint(), entry.destination());
            if (originals.putIfAbsent(registration.identity(), new ModelDescription(entry)) != null) {
                throw RuleRefusal.refused(
                        RefusalRule.DUPLICATE,
                        "original model identity",
                        new IllegalArgumentException("Duplicate original model identity"));
            }
        }

        Map<ModelKey, ModelDescription> selected = HashMap.newHashMap(currentCount);
        int remainingLinks = bounds.items();
        for (var link : currentLinks.entrySet()) {
            requireItemCount(1, "current model links", remainingLinks, ITEM_COUNT);
            remainingLinks--;
            ModelKey key = require(link.getKey(), "current model key", DEFAULT);
            ModelIdentity identity = require(link.getValue(), "current model identity", DEFAULT);
            if (!key.equals(identity.key())) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "current model key",
                        new IllegalArgumentException("Current model key differs from the selected identity"));
            }
            ModelDescription original = originals.get(identity);
            if (original == null) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "current model identity",
                        new IllegalArgumentException("Current model identity has no original description"));
            }
            selected.put(key, original);
        }
        this.current = selected;
        this.originals = originals;
        models = this.current.keySet().stream()
                .sorted(Comparator.comparing(ModelKey::text))
                .toList();
    }

    public List<ModelKey> models() {
        return models;
    }

    public Optional<ModelDescription> describe(ModelKey model) {
        require(model, "model key", DEFAULT);
        return Optional.ofNullable(current.get(model));
    }

    public Optional<ModelDescription> pinned(ModelIdentity model) {
        require(model, "model identity", DEFAULT);
        return Optional.ofNullable(originals.get(model));
    }

    @NotApi
    public static ModelCatalog assemble(
            Map<ModelKey, ModelIdentity> currentLinks, List<Entry> descriptions, ToolNameLimits namingLimits) {
        return assemble(currentLinks, descriptions, PROFILE, namingLimits);
    }

    @NotApi
    public static ModelCatalog assemble(
            Map<ModelKey, ModelIdentity> currentLinks,
            List<Entry> descriptions,
            ConstructionBounds bounds,
            ToolNameLimits namingLimits) {
        requireBounds(bounds);
        return new ModelCatalog(currentLinks, descriptions, bounds, namingLimits);
    }

    public String toolName(ToolNamingRuleId rule, ToolNameInput input) {
        int maximum = namingLimits.limit(rule);
        return ToolNames.derive(require(input, "tool name input", DEFAULT), maximum);
    }

    @NotApi
    public static final class Entry {

        private final ModelRegistration registration;
        private final DestinationBinding destination;
        private final AdapterIdentity adapter;
        private final Bytes semantics;
        private final Function<CapabilityScope, Optional<ModelDescription.Resources>> resources;

        public Entry(
                ModelRegistration registration,
                DestinationBinding destination,
                AdapterIdentity adapter,
                Bytes semantics) {
            this(registration, destination, adapter, semantics, scope -> Optional.empty());
        }

        private Entry(
                ModelRegistration registration,
                DestinationBinding destination,
                AdapterIdentity adapter,
                Bytes semantics,
                Function<CapabilityScope, Optional<ModelDescription.Resources>> resources) {
            this.registration = require(registration, "original registration", DEFAULT);
            this.destination = require(destination, "original destination", DEFAULT);
            this.adapter = require(adapter, "original adapter", DEFAULT);
            this.semantics = require(semantics, "description semantics", DEFAULT, PLURAL);
            DEFAULT.requireSha256(this.semantics, "description semantics");
            this.resources = require(resources, "resource lookup", DEFAULT);
        }

        public static Entry compiled(
                ModelRegistration registration,
                DestinationBinding destination,
                AdapterIdentity adapter,
                Bytes semantics,
                Function<CapabilityScope, Optional<ModelDescription.Resources>> resources) {
            return new Entry(registration, destination, adapter, semantics, resources);
        }

        ModelRegistration registration() {
            return registration;
        }

        DestinationBinding destination() {
            return destination;
        }

        AdapterIdentity adapter() {
            return adapter;
        }

        Bytes semantics() {
            return semantics;
        }

        Function<CapabilityScope, Optional<ModelDescription.Resources>> resources() {
            return resources;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Entry value
                    && registration.equals(value.registration)
                    && destination.equals(value.destination)
                    && adapter.equals(value.adapter)
                    && semantics.equals(value.semantics);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * (31 * registration.hashCode() + destination.hashCode()) + adapter.hashCode())
                    + semantics.hashCode();
        }

        @Override
        public String toString() {
            return "Entry[registration=" + registration + ", destination=" + destination + ", adapter=" + adapter
                    + ", semantics=" + semantics + "]";
        }
    }
}
