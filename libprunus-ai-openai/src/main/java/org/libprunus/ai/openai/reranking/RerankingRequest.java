package org.libprunus.ai.openai.reranking;

import java.util.List;
import java.util.Optional;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.cache.CacheBlockBytes.ToolBlock;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.outcome.ObservedProcessing;
import org.libprunus.ai.protocol.BlockEncoding;
import org.libprunus.ai.protocol.ProtocolRegistration;
import org.libprunus.ai.protocol.SingleCallProjection;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;
import org.libprunus.ai.protocol.VerifiedDirectRoute;
import org.libprunus.ai.request.CacheIntent;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.NamedValue;
import org.libprunus.ai.request.Reranking;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.Header;
import org.libprunus.ai.wire.HttpMethod;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonToken;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;

final class RerankingRequest implements SingleCallProjection {

    private static final List<Header> HEADERS = List.of(
            Header.builder().name("content-type").value("application/json").build());
    private final ProtocolRegistration registration;
    private final OperationRoute route;
    private final VerifiedDirectRoute profile;

    RerankingRequest(ProtocolRegistration registration, OperationRoute route, VerifiedDirectRoute profile) {
        this.registration = registration;
        this.route = route;
        this.profile = profile;
    }

    record Prepared(FrozenRequest request, RerankingRequest projection, int inputCount, int resultLimit)
            implements Encoding.Encoded {}

    String model() {
        return registration.model().remoteModel();
    }

    ConstructionBounds bounds() {
        return registration.bounds();
    }

    Optional<ObservedProcessing.Verified> processing(OriginalAttempt original) {
        if (original.operation() != AdmissionOperation.SINGLE
                || !route.equals(original.route())
                || !registration.endpoint().destination().equals(original.destination())) {
            return Optional.empty();
        }
        return profile.processing(original);
    }

    @Override
    public Encoding reopen(Input input, Budget budget, FrozenRequest request) {
        var ranking = ranking(input);
        if (request.method() != HttpMethod.POST || !request.path().equals("/v1/rerank")) {
            return new Encoding.Unsupported();
        }
        return new Prepared(request, this, ranking.documents().size(), ranking.resultLimit());
    }

    @Override
    public Encoding encode(Input input, Budget budget) {
        var ranking = ranking(input);
        int maximum = budget.maximumBytes();
        var writer = JsonWriter.ordinary(maximum, JsonOutput.bytes(maximum));
        if (!writer.emit(JsonToken.START_OBJECT, null)
                || !writer.emit(JsonToken.MEMBER_NAME, "model")
                || !writeText(writer, model(), maximum)
                || !writer.emit(JsonToken.MEMBER_NAME, "query")
                || !writeText(writer, ranking.query(), maximum)
                || !writer.emit(JsonToken.MEMBER_NAME, "documents")
                || !writer.emit(JsonToken.START_ARRAY, null)) {
            return new Encoding.TooLarge();
        }
        for (String document : ranking.documents()) {
            if (!writeText(writer, document, maximum)) {
                return new Encoding.TooLarge();
            }
        }
        writer.emit(JsonToken.END_ARRAY, null);
        writer.emit(JsonToken.MEMBER_NAME, "top_n");
        int count = ranking.documents().size();
        writer.emit(JsonToken.NUMBER, Integer.toString(count));
        writer.emit(JsonToken.END_OBJECT, null);
        if (!(writer.finish() instanceof JsonWriteResult.Written written)) {
            return new Encoding.TooLarge();
        }
        var request = FrozenRequest.builder(bounds())
                .method(HttpMethod.POST)
                .path("/v1/rerank")
                .headers(HEADERS)
                .body(written.utf8())
                .build();
        return new Prepared(request, this, count, ranking.resultLimit());
    }

    private static boolean writeText(JsonWriter writer, String text, int maximumBytes) {
        if (text.length() > maximumBytes) {
            RuleRefusal.record(RefusalRule.LIMIT_EXCEEDED, "reranking request bytes");
            return false;
        }
        return writer.emit(JsonToken.STRING, text);
    }

    private Reranking ranking(Input input) {
        var selection = input.request().route();
        if (input.plan().registration() != registration
                || !selection.model().equals(registration.model().identity())
                || selection.delivery() != route.delivery()
                || !selection.processing().equals(route.processing())
                || input.request().cache() != CacheIntent.DISABLED
                || !(input.request().input() instanceof Reranking ranking)
                || ranking.documents().size() > bounds().items()) {
            throw RuleRefusal.refused(
                    RefusalRule.BINDING,
                    "reranking request",
                    new IllegalArgumentException("Request does not match the compiled reranking route"));
        }
        return ranking;
    }

    @Override
    public BlockEncoding projectBinding(NamedValue value, int maximumBytes) {
        return BlockEncoding.Problem.BINDING_MISMATCH;
    }

    @Override
    public ToolBlock projectTool(String providerName, FunctionTool tool) {
        throw new IllegalArgumentException("Reranking does not accept function tools");
    }
}
