package org.libprunus.ai.http;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT;

import com.sun.management.ThreadMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.WritableByteChannel;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.function.Function;
import java.util.function.LongSupplier;
import org.apache.hc.core5.concurrent.FutureCallback;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.EntityDetails;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.impl.BasicEntityDetails;
import org.apache.hc.core5.http.impl.BasicHttpTransportMetrics;
import org.apache.hc.core5.http.impl.nio.DefaultHttpRequestWriterFactory;
import org.apache.hc.core5.http.impl.nio.DefaultHttpResponseParserFactory;
import org.apache.hc.core5.http.impl.nio.LengthDelimitedDecoder;
import org.apache.hc.core5.http.impl.nio.LengthDelimitedEncoder;
import org.apache.hc.core5.http.nio.DataStreamChannel;
import org.apache.hc.core5.http.nio.NHttpMessageParser;
import org.apache.hc.core5.http.nio.NHttpMessageWriter;
import org.apache.hc.core5.http.nio.RequestChannel;
import org.apache.hc.core5.http.nio.SessionInputBuffer;
import org.apache.hc.core5.http.nio.SessionOutputBuffer;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.http.protocol.HttpCoreContext;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.admission.LargeResponsePermits;
import org.libprunus.ai.admission.PermitResult;
import org.libprunus.ai.admission.SendCapacityPool;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.clock.CancellationSignal;
import org.libprunus.ai.identity.AccountId;
import org.libprunus.ai.identity.CacheDomain;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.EndpointId;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.identity.ModelKey;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.ai.identity.QuotaDomain;
import org.libprunus.ai.identity.ReceiverId;
import org.libprunus.ai.identity.SendDomain;
import org.libprunus.ai.protocol.CallPolicy;
import org.libprunus.ai.protocol.TransportConfiguration;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.routing.CacheIsolation;
import org.libprunus.ai.routing.EndpointAuthentication;
import org.libprunus.ai.routing.EndpointRegistration;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.HttpMethod;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.core.bytes.Bytes;

final class HttpAllocationWorkload implements AutoCloseable, TransportExchange.ResponseSink, FutureCallback<Void> {
    private static final int BUFFER_BYTES = HttpResponseConsumer.RECEIVE_CREDIT;
    private static final String RECEIPT = "{\"receipt\":\"" + "v".repeat(1008) + "\"}";
    private static final int RECEIPT_BYTES = RECEIPT.length();

    private final ThreadMXBean threadMeasurements = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private final Thread measuredThread = Thread.currentThread();
    private final FrozenRequest request;
    private final ReceptionLimits limits = ReceptionLimits.builder()
            .wireBytes(RECEIPT_BYTES)
            .decodedBytes(RECEIPT_BYTES)
            .records(1)
            .recordBytes(RECEIPT_BYTES)
            .build();
    private final DestinationBinding destination = new DestinationBinding(
            new EndpointId("allocation-endpoint"),
            new ReceiverId("allocation-receiver"),
            new AccountId("allocation-account"));
    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1);
    private final ExchangeSender sender;
    private final HttpClientAssembly assembly;
    private final HttpClientAssembly.BoundEndpoint endpoint;
    private final TransportSubmission.OriginalAttempt original;
    private final SenderTicket ticket;
    private final TransportSubmission submission;
    private final NHttpMessageWriter<HttpRequest> writer = DefaultHttpRequestWriterFactory.INSTANCE.create();
    private final SessionOutputBuffer output;
    private final NHttpMessageParser<HttpResponse> parser = DefaultHttpResponseParserFactory.INSTANCE.create();
    private final SessionInputBuffer input;
    private final ByteBuffer reply = ByteBuffer.wrap(
            ("HTTP/1.1 200 OK\r\nContent-Length: " + RECEIPT_BYTES + "\r\n\r\n" + RECEIPT).getBytes(US_ASCII));
    private final ByteBuffer decoded = ByteBuffer.allocate(BUFFER_BYTES);
    private final BodyPipe pipe = new BodyPipe();
    private final ReplyChannel peer = new ReplyChannel();
    private final RequestChannel requestChannel = this::writeHead;
    private final @Nullable CallHeaders callHeaders;

    private long records;
    private long completions;
    private long heads;
    private long librarySend;
    private long libraryReceive;
    private long apacheSend;
    private long apacheReceive;

    record SessionBuffers(SessionInputBuffer input, SessionOutputBuffer output) {}

    enum HeaderPath {
        BASELINE,
        POLICY
    }

    enum HeaderShape {
        NONE,
        FIXED,
        VALUES
    }

    record CallHeaders(HeaderShape shape, HeaderPath path) {}

    record Sample(long bytes, long cpuNanos) {}

    HttpAllocationWorkload(
            int bodyBytes, SessionBuffers buffers, Function<ExchangeSender, HttpClientAssembly> assemblyOf) {
        this(bodyBytes, buffers, assemblyOf, null);
    }

    HttpAllocationWorkload(
            int bodyBytes,
            SessionBuffers buffers,
            Function<ExchangeSender, HttpClientAssembly> assemblyOf,
            @Nullable CallHeaders callHeaders) {
        this.callHeaders = callHeaders;
        input = buffers.input();
        output = buffers.output();
        request = FrozenRequest.builder(PROFILE)
                .method(HttpMethod.POST)
                .path("/allocation")
                .headers(List.of())
                .body(Bytes.copyOf(new byte[bodyBytes]))
                .build();
        var registration = EndpointRegistration.builder(PROFILE)
                .destination(destination)
                .origin(URI.create("http://example.org"))
                .region("allocation-region")
                .authentication(EndpointAuthentication.none())
                .cacheDomain(new CacheDomain("allocation-cache"))
                .quotaDomain(new QuotaDomain("allocation-quota"))
                .sendDomain(new SendDomain("allocation-send"))
                .isolation(CacheIsolation.SHARED)
                .connectTimeout(Duration.ofSeconds(1))
                .build();
        var endpointConfiguration = TransportConfiguration.Endpoint.builder(PROFILE)
                .registration(registration)
                .receptionProfiles(List.of(limits))
                .build();
        scheduler.setRemoveOnCancelPolicy(true);
        var capacity = SendCapacityPool.create(1);
        LongSupplier monotonic = () -> 0L;
        var configurationBuilder = TransportConfiguration.builder(PROFILE)
                .endpoints(List.of(endpointConfiguration))
                .capacity(capacity)
                .largeResponsePermits(new NoPause())
                .utc(InstantSource.fixed(Instant.EPOCH))
                .monotonicTime(monotonic)
                .scheduler(scheduler);
        if (callHeaders != null && callHeaders.path() == HeaderPath.POLICY) {
            switch (callHeaders.shape()) {
                case NONE -> {}
                case FIXED -> configurationBuilder.callPolicy(HeaderPolicy.FIXED);
                case VALUES -> configurationBuilder.callPolicy(HeaderPolicy.VALUES);
            }
        }
        var configuration = configurationBuilder.build();
        var fixedRemaining =
                CallWindow.Remaining.builder().total(Duration.ofMinutes(10)).build();
        var originalBuilder = TransportSubmission.OriginalAttempt.builder(PROFILE)
                .exchange(new ExchangeId("allocation-original"))
                .model(new ModelKey("allocation-model"))
                .operation(AdmissionOperation.SINGLE)
                .destination(destination)
                .route(new OperationRoute(
                        Operation.GENERATE, Delivery.SINGLE, new ProcessingId("allocation-processing")))
                .request(request)
                .window(CallWindow.following(() -> fixedRemaining))
                .cancellation(CancellationSignal.none());
        if (callHeaders != null
                && callHeaders.path() == HeaderPath.POLICY
                && callHeaders.shape() == HeaderShape.VALUES) {
            originalBuilder.callValues(HeaderPolicy.VALUES, HeaderPolicy.CONTEXT);
        }
        original = originalBuilder.build();
        sender = ExchangeSender.open(configuration);
        try {
            assembly = assemblyOf.apply(sender);
            endpoint = Objects.requireNonNull(assembly.endpoint(destination));
            ticket = new SenderTicket(
                    sender,
                    original,
                    new SubmissionWindow(original, configuration.utc(), configuration.monotonicTime()),
                    capacity.tryReserve().orElseThrow());
            submission = TransportSubmission.builder(PROFILE)
                    .ticket(ticket)
                    .reception(limits)
                    .format(ReceiveBoundary.Format.JSON)
                    .response(this)
                    .build();
        } catch (RuntimeException | Error failure) {
            sender.close();
            throw failure;
        }
    }

    void run(int exchanges) throws IOException, HttpException {
        long initialCompletions = completions;
        long initialHeads = heads;
        long initialRecords = records;
        librarySend = 0;
        libraryReceive = 0;
        apacheSend = 0;
        apacheReceive = 0;
        for (int exchange = 0; exchange < exchanges; exchange++) {
            receive(send());
        }
        if (completions - initialCompletions != exchanges
                || heads - initialHeads != exchanges
                || records - initialRecords != exchanges) {
            throw new AssertionError("Every original must write its body and deliver exactly one bounded receipt");
        }
    }

    Sample sample(int exchanges) throws IOException, HttpException {
        long bytesBefore = allocatedBytes();
        long cpuBefore = threadMeasurements.getCurrentThreadCpuTime();
        if (cpuBefore < 0) {
            throw new AssertionError("CPU time is unavailable for the workload thread");
        }
        run(exchanges);
        long cpuElapsed = threadMeasurements.getCurrentThreadCpuTime() - cpuBefore;
        return new Sample(allocatedBytes() - bytesBefore, cpuElapsed);
    }

    private HttpCoreContext send() throws IOException, HttpException {
        long started = allocatedBytes();
        assembly.configuration().validateRequest(request, false);
        var producer = HttpRequestProducer.create(request, endpoint, HttpRequestProducer.Method.FROZEN_REQUEST_METHOD);
        if (callHeaders == null || callHeaders.path() == HeaderPath.POLICY) {
            CallPolicy.apply(assembly.configuration().callPolicy().orElse(null), producer, original);
        }
        librarySend += allocatedBytes() - started;

        started = allocatedBytes();
        var context = new HttpCoreContext();
        producer.sendRequest(requestChannel, context);
        apacheSend += allocatedBytes() - started;

        // Producing the body calls back into the Apache encoder measured by BodyPipe.
        long beforeApache = apacheSend;
        started = allocatedBytes();
        producer.produce(pipe);
        librarySend += allocatedBytes() - started - (apacheSend - beforeApache);
        pipe.requireBody(request.body().size());
        return context;
    }

    private void writeHead(HttpRequest head, EntityDetails entity, HttpContext context)
            throws IOException, HttpException {
        if (callHeaders != null && callHeaders.path() == HeaderPath.BASELINE) {
            switch (callHeaders.shape()) {
                case NONE -> {}
                case FIXED -> head.addHeader(HeaderPolicy.CLIENT.name(), HeaderPolicy.CLIENT.value());
                case VALUES -> {
                    head.addHeader(PolicyField.ACCOUNT.headerName(), HeaderPolicy.CONTEXT.account());
                    head.addHeader(PolicyField.REQUEST.headerName(), HeaderPolicy.CONTEXT.request());
                    head.addHeader(PolicyField.REGION.headerName(), HeaderPolicy.CONTEXT.region());
                }
            }
        }
        HttpCoreContext.cast(context).setRequest(head);
        writer.write(head, output);
        output.flush(pipe.wire);
        pipe.open(entity.getContentLength());
    }

    private void receive(HttpCoreContext context) throws IOException, HttpException {
        long started = allocatedBytes();
        reply.rewind();
        parser.reset();
        input.fill(peer);
        var response = parser.parse(input, false);
        var decoder = new LengthDelimitedDecoder(peer, input, new BasicHttpTransportMetrics(), RECEIPT_BYTES);
        var entity = new BasicEntityDetails(RECEIPT_BYTES, ContentType.APPLICATION_JSON);
        apacheReceive += allocatedBytes() - started;

        started = allocatedBytes();
        var exchange = new HttpExchange(ticket, submission, endpoint, assembly);
        try {
            var consumer = HttpResponseConsumer.open(exchange, assembly);
            consumer.consumeResponse(response, entity, context, this);
            decoded.clear();
            while (!decoder.isCompleted()) {
                libraryReceive += allocatedBytes() - started;
                started = allocatedBytes();
                if (decoder.read(decoded) <= 0) {
                    throw new AssertionError("A bounded receipt must make positive progress");
                }
                apacheReceive += allocatedBytes() - started;
                started = allocatedBytes();
                consumer.consume(decoded.flip());
                decoded.clear();
            }
            consumer.streamEnd(List.of());
            consumer.releaseResponse();
        } finally {
            exchange.close();
        }
        libraryReceive += allocatedBytes() - started;
    }

    private long allocatedBytes() {
        if (Thread.currentThread() != measuredThread) {
            throw new AssertionError("Allocation measurement left the workload thread");
        }
        long bytes = threadMeasurements.getCurrentThreadAllocatedBytes();
        if (bytes < 0) {
            throw new AssertionError("Allocated bytes are unavailable for the workload thread");
        }
        return bytes;
    }

    @Override
    public ReceiveBoundary.RecordDisposition head(TransportExchange.ResponseHead head) {
        if (head.status() != 200) {
            throw new AssertionError("Unexpected receipt status " + head.status());
        }
        heads++;
        return ACCEPT;
    }

    @Override
    public ReceiveBoundary.RecordDisposition record(ReceiveBoundary.ReceivedRecord record) {
        if (record.data().size() != RECEIPT_BYTES) {
            throw new AssertionError("Receipt bytes differ from the bounded workload");
        }
        records++;
        return ACCEPT;
    }

    @Override
    public void completed(Void unused) {
        completions++;
    }

    @Override
    public void failed(Exception failure) {
        throw new AssertionError(failure);
    }

    @Override
    public void cancelled() {
        throw new AssertionError("The receipt was cancelled");
    }

    @Override
    public void close() {
        try {
            ticket.capacity.close();
        } finally {
            sender.close();
        }
    }

    private final class BodyPipe implements DataStreamChannel {
        private final SinkChannel wire = new SinkChannel();
        private @Nullable LengthDelimitedEncoder encoder;

        void open(long length) {
            wire.count = 0;
            encoder = new LengthDelimitedEncoder(wire, output, new BasicHttpTransportMetrics(), length);
        }

        @Override
        public void requestOutput() {}

        @Override
        public int write(ByteBuffer source) throws IOException {
            long started = allocatedBytes();
            int written = Objects.requireNonNull(encoder).write(source);
            apacheSend += allocatedBytes() - started;
            return written;
        }

        @Override
        public void endStream(List<? extends Header> trailers) throws IOException {
            long started = allocatedBytes();
            Objects.requireNonNull(encoder).complete(trailers);
            apacheSend += allocatedBytes() - started;
        }

        @Override
        public void endStream() throws IOException {
            long started = allocatedBytes();
            Objects.requireNonNull(encoder).complete();
            apacheSend += allocatedBytes() - started;
        }

        void requireBody(long bodyBytes) {
            if (!Objects.requireNonNull(encoder).isCompleted() || wire.count != bodyBytes) {
                throw new AssertionError("Original body did not reach the encoder intact");
            }
        }
    }

    private static final class SinkChannel implements WritableByteChannel {
        private long count;

        @Override
        public int write(ByteBuffer source) {
            int bytes = source.remaining();
            count += bytes;
            source.position(source.limit());
            return bytes;
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void close() {}
    }

    private final class ReplyChannel implements ReadableByteChannel {
        @Override
        public int read(ByteBuffer sink) {
            if (!reply.hasRemaining()) {
                return -1;
            }
            int bytes = Math.min(sink.remaining(), reply.remaining());
            int limit = reply.limit();
            reply.limit(reply.position() + bytes);
            sink.put(reply);
            reply.limit(limit);
            return bytes;
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void close() {}
    }

    private static final class NoPause implements LargeResponsePermits {
        @Override
        public long thresholdBytes() {
            return Long.MAX_VALUE;
        }

        @Override
        public PermitResult acquire(CallWindow window, CancellationSignal cancellation) {
            throw new AssertionError("A bounded receipt did not need a permit wait");
        }
    }

    private record HeaderContext(String account, String request, String region) {}

    private enum PolicyField implements CallPolicy.Field {
        ACCOUNT("X-Call-Account", CallPolicy.Presence.REQUIRED),
        REQUEST("X-Call-Request", CallPolicy.Presence.OPTIONAL),
        REGION("X-Call-Region", CallPolicy.Presence.OPTIONAL);

        private final String headerName;
        private final CallPolicy.Presence presence;

        PolicyField(String headerName, CallPolicy.Presence presence) {
            this.headerName = headerName;
            this.presence = presence;
        }

        @Override
        public String headerName() {
            return headerName;
        }

        @Override
        public CallPolicy.Presence presence() {
            return presence;
        }
    }

    private enum NoField implements CallPolicy.Field {
        ;

        @Override
        public String headerName() {
            throw new AssertionError("No value fields");
        }

        @Override
        public CallPolicy.Presence presence() {
            throw new AssertionError("No value fields");
        }
    }

    private static final class HeaderPolicy {
        private static final org.libprunus.ai.wire.Header CLIENT = org.libprunus.ai.wire.Header.builder(PROFILE)
                .name("X-Client-Tag")
                .value("fixture")
                .build();
        private static final HeaderContext CONTEXT =
                new HeaderContext("sample-account", "sample-request", "sample-region");
        private static final CallPolicy<HeaderContext, NoField> FIXED =
                new CallPolicy<>(NoField.class, PROFILE, CLIENT) {
                    @Override
                    protected void write(HeaderContext values, Sink<NoField> sink) {
                        throw new AssertionError("A fixed policy has no offered values");
                    }
                };
        private static final CallPolicy<HeaderContext, PolicyField> VALUES =
                new CallPolicy<>(PolicyField.class, PROFILE) {
                    @Override
                    protected void write(HeaderContext values, Sink<PolicyField> sink) {
                        sink.put(PolicyField.ACCOUNT, values.account());
                        sink.put(PolicyField.REQUEST, values.request());
                        sink.put(PolicyField.REGION, values.region());
                    }
                };
    }
}
