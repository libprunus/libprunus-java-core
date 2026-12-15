package org.libprunus.ai.openai.registration.fixture;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.catalog.RetentionMechanism;
import org.libprunus.ai.identity.AccountId;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.EndpointId;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.ai.identity.ReceiverId;
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies;
import org.libprunus.ai.openai.responses.fixture.ResponsesRegistration;
import org.libprunus.ai.protocol.ProtocolRegistration;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;

public final class FileBatchFixture {

    public static final String MODEL = ResponsesRegistration.REMOTE_MODEL;
    public static final OperationRoute BATCH_ROUTE =
            new OperationRoute(Operation.GENERATE, Delivery.BATCH, new ProcessingId("selected"));
    public static final DestinationBinding DESTINATION =
            new DestinationBinding(new EndpointId("catalog"), new ReceiverId("receiver"), new AccountId("account"));

    private FileBatchFixture() {}

    public static ProtocolRegistration registration(OperationRoute route, Optional<RetentionMechanism> omitted) {
        var fixture = new ResponsesRegistration();
        fixture.omitted = omitted;
        return fixture.build(
                route,
                MODEL,
                DESTINATION,
                ReceptionLimits.builder().recordBytes(8192).records(12).build());
    }

    public static final Bytes MEMBER_RESPONSE = memberResponse();

    private static Bytes memberResponse() {
        var body = ResponsesPeerReplies.envelope(new JsonObject(List.of(
                new JsonMember("id", new JsonString("answer-leaf")),
                new JsonMember("model", new JsonString(MODEL)),
                new JsonMember(
                        "output", new JsonArray(List.of(ResponsesPeerReplies.outputMessage("message-leaf", "Green")))),
                new JsonMember(
                        "usage",
                        new JsonObject(List.of(
                                new JsonMember("input_tokens", new JsonNumber("12")),
                                new JsonMember(
                                        "input_tokens_details",
                                        new JsonObject(List.of(new JsonMember("cached_tokens", new JsonNumber("4"))))),
                                new JsonMember("output_tokens", new JsonNumber("2")),
                                new JsonMember(
                                        "output_tokens_details",
                                        new JsonObject(
                                                List.of(new JsonMember("reasoning_tokens", new JsonNumber("0"))))),
                                new JsonMember("total_tokens", new JsonNumber("14"))))))));
        var line = new JsonObject(List.of(
                new JsonMember("id", new JsonString("batch-line")),
                new JsonMember("custom_id", new JsonString("leaf")),
                new JsonMember(
                        "response",
                        new JsonObject(List.of(
                                new JsonMember("status_code", new JsonNumber("200")),
                                new JsonMember("request_id", new JsonString("request-leaf")),
                                new JsonMember("body", body)))),
                new JsonMember("error", JsonNull.NULL)));
        return Bytes.copyOf(ResponsesPeerReplies.text(line).getBytes(StandardCharsets.UTF_8));
    }
}
