package org.libprunus.ai.cache.encoding;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.requireLength;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import org.libprunus.ai.catalog.AnswerKind;
import org.libprunus.ai.catalog.BatchLimits;
import org.libprunus.ai.catalog.CacheBoundary;
import org.libprunus.ai.catalog.CacheClearControl;
import org.libprunus.ai.catalog.CacheProfile;
import org.libprunus.ai.catalog.CacheReuseControl;
import org.libprunus.ai.catalog.CacheUse;
import org.libprunus.ai.catalog.CapabilityScope;
import org.libprunus.ai.catalog.EmbeddingCapability;
import org.libprunus.ai.catalog.EmbeddingProjection;
import org.libprunus.ai.catalog.MediaKind;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.PhysicalResourceConstraint;
import org.libprunus.ai.catalog.ProcessingProfile;
import org.libprunus.ai.catalog.ProtectedBlockConstraint;
import org.libprunus.ai.catalog.ReasoningCapabilities;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.catalog.RegionCoverage;
import org.libprunus.ai.catalog.ResidencyPolicy;
import org.libprunus.ai.catalog.ResourceLimit;
import org.libprunus.ai.catalog.RetentionBounds;
import org.libprunus.ai.catalog.RetentionPolicy;
import org.libprunus.ai.catalog.RouteCacheRestrictions;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.catalog.SchemaFeature;
import org.libprunus.ai.catalog.SearchCapabilities;
import org.libprunus.ai.catalog.ToolCount;
import org.libprunus.ai.catalog.ToolNameLimits;
import org.libprunus.ai.catalog.ToolOutputCapabilities;
import org.libprunus.ai.catalog.VerifiedErasure;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.reasoning.ReasoningEffort;
import org.libprunus.ai.routing.EndpointRegistration;
import org.libprunus.ai.routing.PhysicalSlot;
import org.libprunus.ai.routing.SlotCandidate;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.ai.search.SearchDomains;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

public final class ModelDescriptionSemantics {

    private static final String SUBJECT = "model description semantics";
    private static final BoundRefusal BYTE_LIMIT = BoundRefusal.withMessage(
            DEFAULT, RefusalRule.LIMIT_EXCEEDED, "Model description semantics exceeds the byte limit");
    private static final long MAXIMUM_SAFE_INTEGER = (1L << 53) - 1;

    private ModelDescriptionSemantics() {}

    public static Bytes digest(
            ModelRegistration compiled, EndpointRegistration endpoint, ToolNameLimits namingLimits, int maximumBytes) {
        DEFAULT.requirePositive(maximumBytes, SUBJECT);
        requireLength(maximumBytes, SUBJECT, Bytes.MAXIMUM_SIZE, BYTE_LIMIT);
        require(compiled, "model registration", DEFAULT);
        require(endpoint, "endpoint registration", DEFAULT);
        DestinationBinding.requireDestination(compiled.endpoint(), endpoint.destination());
        int maximumName = require(namingLimits, "compiled tool name limits", DEFAULT, PLURAL)
                .limit(compiled.namingRule());
        JsonObject tree = new Projection(maximumBytes).model(compiled, endpoint, maximumName);
        var digest = FramedBytes.sha256();
        digest.update(encode(tree, maximumBytes).asReadOnlyBuffer());
        return Bytes.copyOf(digest.digest());
    }

    private static Bytes encode(JsonValue value, int maximumBytes) {
        return CanonicalSemantics.encode(value, maximumBytes, SUBJECT, BYTE_LIMIT, BYTE_LIMIT);
    }

    private static final class Projection {

        private final int maximumBytes;
        private int remainingEntries;

        private Projection(int maximumBytes) {
            this.maximumBytes = maximumBytes;
            remainingEntries = maximumBytes;
        }

        private JsonObject model(ModelRegistration compiled, EndpointRegistration endpoint, int toolNameLimit) {
            List<JsonMember> destination = new ArrayList<>(destination(endpoint.destination()));
            destination.addAll(List.of(
                    member("origin", text(endpoint.origin().toString())),
                    member("cacheDomain", text(endpoint.cacheDomain().text())),
                    member("isolation", text(endpoint.isolation().spelling()))));
            return object(
                    member("version", text("model-description-semantics-v1")),
                    member("modelRevision", text(compiled.identity().revision().text())),
                    member("remoteModel", text(compiled.remoteModel())),
                    member("protocol", text(compiled.protocol().text())),
                    member(
                            "toolNamingRule",
                            object(
                                    member("id", text(compiled.namingRule().text())),
                                    member("maximumLength", number(toolNameLimit)))),
                    member("destination", new JsonObject(destination)),
                    member("processing", canonicallySorted(compiled.processing(), this::processing)),
                    member(
                            "routes",
                            canonicallySorted(
                                    compiled.routes().entrySet(), entry -> route(entry.getKey(), entry.getValue()))),
                    member("capabilities", capabilities(compiled)));
        }

        private JsonObject processing(ProcessingProfile profile) {
            var reconciliation = profile.reconciliation();
            var resources = profile.resources();
            return object(
                    member("id", text(profile.id().text())),
                    member("cache", cache(profile.cache())),
                    member("residency", residency(profile.residency())),
                    member(
                            "resources",
                            object(
                                    member("limits", canonicallySorted(resources.limits(), this::limit)),
                                    member("physical", canonicallySorted(resources.physical(), this::physical)))),
                    member(
                            "reconciliation",
                            object(
                                    member("duration", duration(reconciliation.duration())),
                                    member("start", text(reconciliation.start().spelling())))));
        }

        private JsonObject residency(ResidencyPolicy policy) {
            return object(
                    member("endpoint", text(policy.endpoint().text())),
                    member("processing", text(policy.processing().text())),
                    member("processingRegions", regions(policy.processingRegions())),
                    member("retentionRegions", regions(policy.retentionRegions())));
        }

        private JsonObject regions(RegionCoverage coverage) {
            return object(
                    member("allowed", canonicallySorted(coverage.allowed(), region -> text(region.text()))),
                    member("guarantee", text(coverage.guarantee().spelling())));
        }

        private JsonObject limit(ResourceLimit limit) {
            return object(
                    member("kind", text(limit.kind().spelling())),
                    member("maximum", number(limit.maximum())),
                    member("unit", text(limit.unit().spelling())),
                    member("scope", scope(limit.scope())));
        }

        private JsonObject physical(PhysicalResourceConstraint constraint) {
            var topology = constraint.topology();
            var hardBounds = canonicallySorted(
                    topology.hardTaskBounds().entrySet(),
                    entry -> object(
                            member("slot", slot(entry.getKey())), member("duration", duration(entry.getValue()))));
            var candidates = canonicallySorted(topology.candidates(), this::candidate);
            var exclusiveLimits =
                    canonicallySorted(topology.registration().exclusiveLimits().entrySet(), entry -> {
                        var value = entry.getValue();
                        return object(
                                member("slot", slot(entry.getKey())),
                                member("hardTaskBound", duration(value.hardTaskBound())),
                                member("nPredict", number(value.maximumPredictedTokens())),
                                member("serverTaskLimit", duration(value.serverTaskLimit())));
                    });
            return object(
                    member("scope", scope(constraint.scope())),
                    member("mode", text(topology.mode().spelling())),
                    member("candidates", candidates),
                    member("hardTaskBounds", hardBounds),
                    member("exclusiveLimits", exclusiveLimits));
        }

        private JsonObject candidate(SlotCandidate candidate) {
            return object(
                    member("instance", text(candidate.instance().text())), member("slot", slot(candidate.physical())));
        }

        private JsonObject route(OperationRoute route, RouteConstraints facts) {
            List<JsonMember> members = routeIdentity(route);
            members.addAll(List.of(
                    member("retention", retention(facts.retention())),
                    member(
                            "transport",
                            object(
                                    member(
                                            "encodedRequestBytes",
                                            number(facts.transport().encodedRequestBytes())),
                                    member(
                                            "reception",
                                            reception(facts.transport().reception())))),
                    member("cache", restrictions(facts.cache()))));
            facts.embedding().ifPresent(embedding -> members.add(member("embedding", embedding(embedding))));
            facts.batch().ifPresent(batch -> members.add(member("batch", batch(batch))));
            return new JsonObject(members);
        }

        private JsonObject retention(RetentionPolicy policy) {
            return new JsonObject(policy.mechanisms().entrySet().stream()
                    .map(entry -> member(entry.getKey().spelling(), retention(entry.getValue())))
                    .toList());
        }

        private JsonObject retention(RetentionBounds facts) {
            return object(
                    member("minimumLife", duration(facts.minimumLife())),
                    member("maximumRetention", duration(facts.maximumRetention())),
                    member("verifiedErasure", bool(facts.verifiedErasure())),
                    member("erasures", canonicallySorted(facts.erasures(), this::erasure)));
        }

        private JsonObject erasure(VerifiedErasure proof) {
            return object(
                    member("method", text(proof.method().text())),
                    member("destination", new JsonObject(destination(proof.destination()))),
                    member("route", new JsonObject(routeIdentity(proof.route()))));
        }

        private JsonObject restrictions(RouteCacheRestrictions restrictions) {
            return object(
                    member("allowedUses", labels(restrictions.allowedUses(), CacheUse::spelling)),
                    member("profiles", canonicallySorted(restrictions.profiles(), this::cache)));
        }

        private JsonObject cache(CacheProfile profile) {
            return object(
                    member("mechanism", text(profile.mechanism().spelling())),
                    member("domain", text(profile.domain().text())),
                    member("allowedUses", labels(profile.allowedUses(), CacheUse::spelling)),
                    member("boundaries", labels(profile.boundaries(), CacheBoundary::spelling)),
                    member("reuseControls", labels(profile.reuseControls(), CacheReuseControl::spelling)),
                    member("clearControls", labels(profile.clearControls(), CacheClearControl::spelling)));
        }

        private JsonObject embedding(EmbeddingCapability capability) {
            JsonObject projection = switch (capability.projection()) {
                case EmbeddingProjection.Remote ignored -> object(member("kind", text("remote")));
                case EmbeddingProjection.Local local ->
                    object(
                            member("kind", text("local")),
                            member("pooling", text(local.pooling().spelling())),
                            member("normalization", text(local.normalization().spelling())));
            };
            return object(
                    member("defaultDimension", number(capability.defaultDimension())),
                    member(
                            "requestedDimensions",
                            canonicallySorted(
                                    capability.requestedDimensions(), dimension -> number(dimension.longValue()))),
                    member("projection", projection));
        }

        private JsonObject capabilities(ModelRegistration model) {
            JsonObject operations = new JsonObject(model.operations().allowed().entrySet().stream()
                    .map(entry -> member(entry.getKey().spelling(), labels(entry.getValue(), Delivery::spelling)))
                    .toList());
            ToolOutputCapabilities tools = model.toolsAndOutput();
            return object(
                    member("operations", operations),
                    member("search", search(model.search())),
                    member("reasoning", reasoning(model.reasoning())),
                    member(
                            "toolsAndOutput",
                            object(
                                    member("tools", labels(tools.tools(), ToolCount::spelling)),
                                    member("answers", labels(tools.answers(), AnswerKind::spelling)),
                                    member("strictness", labels(tools.strictness(), Strictness::spelling)),
                                    member("schema", labels(tools.schema(), SchemaFeature::spelling)),
                                    member("media", labels(tools.media(), MediaKind::spelling)))));
        }

        private JsonObject search(SearchCapabilities search) {
            var domains = search.domains().entrySet().stream()
                    .map(entry -> member(entry.getKey().spelling(), searchDomains(entry.getValue())))
                    .toList();
            return object(
                    member("canForceSearch", bool(search.canForceSearch())),
                    member("domains", new JsonObject(domains)));
        }

        private JsonValue searchDomains(SearchDomains domains) {
            return switch (domains) {
                case SearchDomains.All ignored -> text("all");
                case SearchDomains.Named named -> canonicallySorted(named.domains(), domain -> text(domain.ascii()));
            };
        }

        private JsonObject reasoning(ReasoningCapabilities reasoning) {
            claim(reasoning.protectedBlocks().size());
            List<JsonValue> ordered = reasoning.protectedBlocks().stream()
                    .<JsonValue>map(this::protectedBlock)
                    .toList();
            return object(
                    member("efforts", labels(reasoning.efforts(), ReasoningEffort::spelling)),
                    member("mayOmit", bool(reasoning.mayOmit())),
                    member("summaries", bool(reasoning.summaries())),
                    member("protectedBlocks", new JsonArray(ordered)));
        }

        private JsonObject protectedBlock(ProtectedBlockConstraint block) {
            return object(
                    member("kind", text(block.kind().spelling())),
                    member("required", bool(block.required())),
                    member("content", text(block.content().spelling())),
                    member("signature", text(block.signature().spelling())),
                    member("scopes", canonicallySorted(block.scopes(), ModelDescriptionSemantics::scope)),
                    member(
                            "position",
                            object(
                                    member(
                                            "protocol",
                                            text(block.position().protocol().text())),
                                    member("path", text(block.position().path())))));
        }

        private <T extends Enum<T>> JsonArray labels(Collection<T> source, Function<T, String> spelling) {
            claim(source.size());
            return new JsonArray(source.stream()
                    .map(spelling)
                    .sorted()
                    .<JsonValue>map(ModelDescriptionSemantics::text)
                    .toList());
        }

        private <T> JsonArray canonicallySorted(Collection<T> values, Function<T, JsonValue> project) {
            claim(values.size());
            if (values.size() < 2) {
                return new JsonArray(values.stream().map(project).toList());
            }
            List<OrderedValue> ordered = new ArrayList<>(values.size());
            int remainingBytes = maximumBytes;
            for (T value : values) {
                requireLength(1, SUBJECT, remainingBytes, BYTE_LIMIT);
                JsonValue projected = project.apply(value);
                Bytes canonical = encode(projected, remainingBytes);
                remainingBytes -= canonical.size();
                ordered.add(new OrderedValue(projected, canonical.asReadOnlyBuffer()));
            }
            ordered.sort(Comparator.comparing(OrderedValue::canonical, ModelDescriptionSemantics::compareUnsigned));
            return new JsonArray(ordered.stream().map(OrderedValue::value).toList());
        }

        private void claim(int entries) {
            if (entries > remainingEntries) {
                throw DEFAULT.invalid(
                        RefusalRule.LIMIT_EXCEEDED, SUBJECT, "Model description semantics exceed the byte budget");
            }
            remainingEntries -= entries;
        }
    }

    private record OrderedValue(JsonValue value, ByteBuffer canonical) {}

    private static int compareUnsigned(ByteBuffer first, ByteBuffer second) {
        int difference = first.mismatch(second);
        if (difference == -1) {
            return 0;
        }
        if (difference == Math.min(first.remaining(), second.remaining())) {
            return Integer.compare(first.remaining(), second.remaining());
        }
        return Integer.compare(
                Byte.toUnsignedInt(first.get(first.position() + difference)),
                Byte.toUnsignedInt(second.get(second.position() + difference)));
    }

    private static JsonObject reception(ReceptionLimits limits) {
        return object(
                member("headerCount", number(limits.headerCount())),
                member("headerBytes", number(limits.headerBytes())),
                member("wireBytes", number(limits.wireBytes())),
                member("decodedBytes", number(limits.decodedBytes())),
                member("records", number(limits.records())),
                member("recordBytes", number(limits.recordBytes())),
                member("jsonDepth", number(limits.jsonDepth())),
                member("observationBytes", number(limits.observationBytes())),
                member("bodyIdle", duration(limits.bodyIdle())));
    }

    private static JsonObject batch(BatchLimits limits) {
        return object(
                member("maximumMembers", number(limits.maximumMembers())),
                member("resultWindow", duration(limits.resultWindow())));
    }

    private static JsonObject slot(PhysicalSlot slot) {
        return object(member("backend", text(slot.backend().text())), member("number", number(slot.number())));
    }

    private static JsonObject scope(CapabilityScope scope) {
        List<JsonMember> members = routeIdentity(scope.route());
        scope.invocation().ifPresent(invocation -> members.add(member("invocation", text(invocation.spelling()))));
        return new JsonObject(members);
    }

    private static List<JsonMember> routeIdentity(OperationRoute route) {
        return new ArrayList<>(List.of(
                member("operation", text(route.operation().spelling())),
                member("delivery", text(route.delivery().spelling())),
                member("processing", text(route.processing().text()))));
    }

    private static List<JsonMember> destination(DestinationBinding destination) {
        return List.of(
                member("endpoint", text(destination.endpoint().text())),
                member("receiver", text(destination.receiver().text())),
                member("account", text(destination.account().text())));
    }

    private static JsonMember member(String name, JsonValue value) {
        return new JsonMember(name, value);
    }

    private static JsonObject object(JsonMember... members) {
        return new JsonObject(List.of(members));
    }

    private static JsonString text(String value) {
        return new JsonString(value);
    }

    private static JsonString duration(Duration value) {
        return text(value.toString());
    }

    private static JsonValue number(long value) {
        String literal = Long.toString(value);
        return value >= -MAXIMUM_SAFE_INTEGER && value <= MAXIMUM_SAFE_INTEGER
                ? new JsonNumber(literal)
                : text(literal);
    }

    private static JsonBoolean bool(boolean value) {
        return value ? JsonBoolean.TRUE : JsonBoolean.FALSE;
    }
}
