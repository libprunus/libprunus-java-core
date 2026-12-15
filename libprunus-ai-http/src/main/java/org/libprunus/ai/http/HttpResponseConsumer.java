package org.libprunus.ai.http;

import static org.libprunus.ai.protocol.TransportSubmission.RetryAfterInspection.INSPECT;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.apache.hc.core5.concurrent.FutureCallback;
import org.apache.hc.core5.http.EntityDetails;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.Method;
import org.apache.hc.core5.http.nio.AsyncResponseConsumer;
import org.apache.hc.core5.http.nio.CapacityChannel;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.http.protocol.HttpCoreContext;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.LargeResponsePermit;
import org.libprunus.ai.admission.PermitResult;
import org.libprunus.ai.outcome.ObservationProblem;
import org.libprunus.ai.outcome.ReceivedHeaders;
import org.libprunus.ai.outcome.ReceptionRefusal;
import org.libprunus.ai.outcome.RedirectResponse;
import org.libprunus.ai.outcome.RetryAfter;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.TransportExchange.ResponseHead;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition;
import org.libprunus.core.bytes.Bytes;

final class HttpResponseConsumer implements AsyncResponseConsumer<Void> {

    static final int RECEIVE_CREDIT = 8_192;
    private static final Bytes EMPTY = Bytes.copyOf(new byte[0]);

    private enum BodyState {
        READING,
        WATCHING_THRESHOLD,
        AWAITING_PERMIT,
        REPLAYING,
        RESUMED,
        RELEASED
    }

    private final HttpExchange exchange;
    private final HttpClientAssembly assembly;
    private @Nullable FutureCallback<Void> completion;
    private @Nullable ReceiveBoundary boundary;
    private @Nullable ReceivedHeaders fields;
    private @Nullable RetryAfter retryAfter;
    private BodyState bodyState = BodyState.READING;
    private @Nullable ResponseBodyPause pause;
    private @Nullable LargeResponsePermit bodyPermit;
    private int status;
    private boolean stopped;
    private boolean interruptedDelivery;
    private Bytes redirectBody = EMPTY;

    private HttpResponseConsumer(HttpExchange exchange, HttpClientAssembly assembly) {
        this.exchange = exchange;
        this.assembly = assembly;
    }

    static HttpResponseConsumer open(HttpExchange exchange, HttpClientAssembly assembly) {
        return new HttpResponseConsumer(exchange, assembly);
    }

    @Override
    public void consumeResponse(
            HttpResponse response, @Nullable EntityDetails entity, HttpContext context, FutureCallback<Void> callback)
            throws IOException {
        boolean closeAfterHead = false;
        synchronized (exchange) {
            if (exchange.isDone() || exchange.original().cancellation().cancelled()) {
                throw new InterruptedIOException("Exchange is closed");
            }
            var request = HttpCoreContext.cast(context).getRequest();
            if (request == null || Method.CONNECT.isSame(request.getMethod())) {
                requireReceive();
                if (request == null) {
                    throw receptionRefused(ObservationProblem.TRANSPORT_UNKNOWN);
                }
                exchange.recordAuthorityRefusal(null);
                throw new IOException("Proxy refused CONNECT");
            }
            int responseStatus = response.getCode();
            if (!TransportEvidence.isValidStatus(responseStatus)) {
                throw receptionRefused(ReceptionRefusal.STATUS);
            }
            requireReceive();
            var observed = exchange.configuration().utc().instant();
            requireReceive();
            completion = callback;
            status = responseStatus;
            exchange.responseObserved(observed);
            var limits = exchange.submission().reception();
            Header[] headers = response.getHeaders();
            if (!ReceivedHeaders.admitsCount(limits, headers.length)) {
                throw receptionRefused(ReceptionRefusal.HEADER_COUNT);
            }
            var builder = ReceivedHeaders.builder(limits);
            try {
                for (Header field : headers) {
                    builder.accept(field.getName(), field.getValue());
                }
                fields = builder.build();
            } catch (IllegalArgumentException failure) {
                throw receptionRefused(ReceptionRefusal.HEADER_COUNT);
            }
            for (var field : fields.fields()) {
                if ("Content-Encoding".equalsIgnoreCase(field.name()) && !"identity".equalsIgnoreCase(field.value())) {
                    throw receptionRefused(ReceptionRefusal.CONTENT_CODING);
                }
            }
            if (exchange.original().retryAfterInspection() == INSPECT) {
                retryAfter = fields.inspectRetryAfter(observed);
            }
            if (redirect()) {
                requireReceive();
                boundary = ReceiveBoundary.open(ReceiveBoundary.Format.JSON, limits, this::deliver);
            } else {
                var receiver = exchange.submission().response();
                var headBuilder = ResponseHead.builder(exchange.configuration().bounds())
                        .status(status)
                        .headers(fields)
                        .observedAt(observed);
                if (retryAfter != null) {
                    headBuilder.retryAfter(retryAfter);
                }
                var head = headBuilder.build();
                requireReceive();
                if (receiver.head(head) == RecordDisposition.STOP) {
                    stopped = true;
                    throw new IOException("Response sink stopped");
                }
                closeAfterHead = !exchange.mayReceiveBody();
                if (!closeAfterHead) {
                    boundary = ReceiveBoundary.open(
                            receiver.framing(head, exchange.submission().format()), limits, this::deliver);
                }
            }
            if (!closeAfterHead && entity != null && !exchange.isDone()) {
                long length = entity.getContentLength();
                long threshold = assembly.largeResponseThreshold();
                if (length > threshold) {
                    requestBodyPermit();
                } else if (length < 0) {
                    bodyState = BodyState.WATCHING_THRESHOLD;
                }
            }
        }
        if (closeAfterHead) {
            exchange.close();
            throw new InterruptedIOException("Exchange is closed");
        }
        if (entity == null) {
            streamEnd(List.of());
        }
    }

    private void requireReceive() throws IOException {
        if (!exchange.mayReceiveBody()) {
            throw new InterruptedIOException("Exchange is closed");
        }
    }

    private RecordDisposition deliver(ReceiveBoundary.ReceivedRecord record) {
        if (!exchange.mayReceiveBody()) {
            interruptedDelivery = true;
            return RecordDisposition.STOP;
        }
        if (redirect()) {
            redirectBody = record.data();
            return RecordDisposition.ACCEPT;
        }
        return exchange.submission().response().record(record);
    }

    private void checkDelivery() throws IOException {
        if (interruptedDelivery) {
            throw new InterruptedIOException("Exchange is closed");
        }
    }

    @Override
    public void updateCapacity(CapacityChannel channel) throws IOException {
        synchronized (exchange) {
            if (boundary != null && boundary.state() == ReceiveBoundary.State.OPEN && !exchange.isDone()) {
                if (bodyState == BodyState.AWAITING_PERMIT) {
                    requireReceive();
                    Objects.requireNonNull(pause).capacity = channel;
                    return;
                }
                int credit = boundary.identityReadAllowance(RECEIVE_CREDIT);
                requireReceive();
                channel.update(credit);
            }
        }
    }

    @Override
    public void consume(ByteBuffer bytes) throws IOException {
        synchronized (exchange) {
            var current = boundary;
            if (current == null || exchange.isDone()) {
                bytes.position(bytes.limit());
                return;
            }
            if (!bytes.hasRemaining()) {
                return;
            }
            int count = bytes.remaining();
            if (bodyState == BodyState.WATCHING_THRESHOLD) {
                requireReceive();
                exchange.bodyProgress();
                consumeBody(current, bytes, assembly.largeResponseThreshold());
                if (!bytes.hasRemaining()) {
                    return;
                }
                count = bytes.remaining();
                requestBodyPermit();
            }
            if (bodyState == BodyState.AWAITING_PERMIT) {
                requireReceive();
                var awaiting = Objects.requireNonNull(pause);
                var limits = exchange.submission().reception();
                long remaining = Math.min(
                        limits.wireBytes() - current.wireBytesAdmitted(),
                        limits.decodedBytes() - current.decodedBytesAdmitted());
                if (count > remaining - awaiting.bufferedBytes()) {
                    current.refuseStagedOverflow();
                    throw receptionRefused(ObservationProblem.RECEIVE_LIMIT);
                }
                // HttpCore 5.4.4 drains bytes already read past granted credit (AbstractHttp1StreamDuplexer.onInput);
                // stage them for replay, never refuse them.
                requireReceive();
                awaiting.retain(bytes);
                return;
            }
            requireReceive();
            exchange.bodyProgress();
            consumeBody(current, bytes, Long.MAX_VALUE);
        }
    }

    private void consumeBody(ReceiveBoundary current, ByteBuffer bytes, long threshold) throws IOException {
        requireReceive();
        current.acceptIdentity(bytes, threshold);
        checkDelivery();
        checkReception(current);
    }

    private void checkReception(ReceiveBoundary current) throws IOException {
        switch (current.state()) {
            case RECEIVE_LIMIT -> throw receptionRefused(ObservationProblem.RECEIVE_LIMIT);
            case RESPONSE_INVALID -> throw receptionRefused(ObservationProblem.RESPONSE_INVALID);
            case STOPPED -> {
                stopped = true;
                throw new IOException("Response sink stopped");
            }
            case OPEN, ENDED -> {}
        }
    }

    private void requestBodyPermit() throws IOException {
        requireReceive();
        var awaiting = new ResponseBodyPause();
        pause = awaiting;
        bodyState = BodyState.AWAITING_PERMIT;
        try {
            awaiting.acquisition = assembly.waitForResponsePermit(() -> acquireAndResume(awaiting));
        } catch (RuntimeException failure) {
            throw receptionRefused(ObservationProblem.TRANSPORT_UNKNOWN);
        }
    }

    private void acquireAndResume(ResponseBodyPause awaiting) {
        try {
            switch (acquire(awaiting)) {
                case PermitResult.Acquired(var permit) -> resume(awaiting, permit);
                case PermitResult.WindowClosed _, PermitResult.Cancelled _ -> exchange.close();
                case null -> exchange.responseBodyFailed(new IOException("Response permit result is required"));
            }
        } catch (RuntimeException failure) {
            exchange.responseBodyFailed(failure);
        }
    }

    private @Nullable PermitResult acquire(ResponseBodyPause awaiting) {
        try {
            if (!exchange.mayReceiveBody()) {
                return new PermitResult.Cancelled();
            }
            var original = exchange.original();
            return assembly.configuration().largeResponsePermits().acquire(original.window(), original.cancellation());
        } finally {
            synchronized (exchange) {
                awaiting.acquisition = null;
            }
        }
    }

    private @Nullable ResponseBodyPause claimPermit(ResponseBodyPause awaiting, LargeResponsePermit permit)
            throws IOException {
        if (bodyState != BodyState.AWAITING_PERMIT || pause != awaiting || exchange.isDone()) {
            return null;
        }
        requireReceive();
        bodyPermit = permit;
        bodyState = BodyState.REPLAYING;
        return awaiting;
    }

    private void resume(ResponseBodyPause awaiting, LargeResponsePermit permit) {
        FutureCallback<Void> callback = null;
        Exception replayFailure = null;
        ResponseBodyPause replaying = null;
        BodyState afterReplay;
        synchronized (exchange) {
            try {
                replaying = claimPermit(awaiting, permit);
                if (replaying != null) {
                    callback = replay(replaying);
                }
            } catch (IOException | RuntimeException failure) {
                replayFailure = failure;
            } finally {
                if (replaying != null) {
                    awaiting.discard();
                }
            }
            afterReplay = bodyState;
        }
        if (replaying == null) {
            LargeResponsePermit.release(permit);
        }
        if (replayFailure != null) {
            exchange.responseBodyFailed(replayFailure);
        } else if (replaying == null || afterReplay == BodyState.REPLAYING) {
            exchange.close();
        } else if (callback != null) {
            callback.completed(null);
        }
    }

    private @Nullable FutureCallback<Void> replay(ResponseBodyPause staged) throws IOException {
        var current = Objects.requireNonNull(boundary);
        var buffered = staged.takeBuffered();
        if (buffered != null) {
            consumeBody(current, buffered, Long.MAX_VALUE);
        }
        if (exchange.isDone()) {
            return null;
        }
        requireReceive();
        FutureCallback<Void> callback = null;
        if (staged.endOfStream) {
            callback = finishBody();
        } else {
            if (staged.capacity != null) {
                int credit = current.identityReadAllowance(RECEIVE_CREDIT);
                requireReceive();
                staged.capacity.update(credit);
            }
        }
        if (bodyState == BodyState.REPLAYING) {
            bodyState = BodyState.RESUMED;
            pause = null;
        }
        return callback;
    }

    @Nullable
    LargeResponsePermit releaseResponse() {
        var previous = bodyState;
        var staged = pause;
        var permit = bodyPermit;
        bodyState = BodyState.RELEASED;
        pause = null;
        bodyPermit = null;
        completion = null;
        boundary = null;
        fields = null;
        retryAfter = null;
        redirectBody = EMPTY;
        return switch (previous) {
            case AWAITING_PERMIT -> {
                Objects.requireNonNull(staged).cancel();
                yield null;
            }
            case REPLAYING -> {
                Objects.requireNonNull(staged).discard();
                yield permit;
            }
            case RESUMED -> permit;
            case READING, WATCHING_THRESHOLD, RELEASED -> null;
        };
    }

    @Override
    public void streamEnd(List<? extends Header> trailers) throws IOException {
        FutureCallback<Void> callback;
        synchronized (exchange) {
            if (exchange.isDone() || completion == null) {
                return;
            }
            requireReceive();
            if (bodyState == BodyState.AWAITING_PERMIT) {
                var awaiting = Objects.requireNonNull(pause);
                awaiting.endOfStream = true;
                awaiting.capacity = null;
                return;
            }
            exchange.suspendBodyIdle();
            callback = finishBody();
        }
        if (callback != null) {
            callback.completed(null);
        }
    }

    private @Nullable FutureCallback<Void> finishBody() throws IOException {
        if (boundary != null && !exchange.isDone()) {
            requireReceive();
            boundary.finish();
            checkDelivery();
            switch (boundary.state()) {
                case RECEIVE_LIMIT -> throw receptionRefused(ObservationProblem.RECEIVE_LIMIT);
                case RESPONSE_INVALID -> throw receptionRefused(ObservationProblem.RESPONSE_INVALID);
                case OPEN, ENDED, STOPPED -> {}
            }
        }
        var callback = completion;
        completion = null;
        return callback;
    }

    private IOException receptionRefused(ReceptionRefusal refusal) {
        exchange.problem(refusal);
        return new IOException("Response reception refused");
    }

    private IOException receptionRefused(ObservationProblem problem) {
        exchange.problem(problem);
        return new IOException("Response reception refused");
    }

    boolean stoppedBySink() {
        return stopped;
    }

    @Nullable
    ReceiveBoundary boundary() {
        return boundary;
    }

    Optional<RedirectResponse> redirectResponse(TransportEvidence evidence) {
        if (redirect()) {
            return Optional.of(new RedirectResponse(
                    exchange.original().exchange(),
                    status,
                    Objects.requireNonNull(fields),
                    redirectBody,
                    evidence,
                    exchange.submission().reception()));
        }
        return Optional.empty();
    }

    void addEvidence(TransportEvidence.Builder evidence) {
        if (status != 0) {
            evidence.status(status);
        }
        if (retryAfter != null) {
            evidence.retryAfter(retryAfter);
        }
    }

    private boolean redirect() {
        return status >= 300 && status < 400;
    }

    @Override
    public void informationResponse(HttpResponse response, HttpContext context) {}

    @Override
    public void failed(Exception failure) {}

    @Override
    public void releaseResources() {}
}
