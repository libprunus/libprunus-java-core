package org.libprunus.ai.client.fixture;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.client.fixture.PeerReply.Drop;
import org.libprunus.ai.client.fixture.PeerReply.KeepOpenRespond;
import org.libprunus.ai.client.fixture.PeerReply.Respond;
import org.libprunus.ai.routing.ProxyTarget;

/**
 * A scripted model endpoint for tests. Any certificate it issues is for tests only.
 *
 * <p>The responder runs on the connection's virtual thread after the request is recorded, concurrently for
 * concurrent connections, and must be thread-safe.
 */
public final class ModelPeer implements AutoCloseable {
    public static final InetAddress LOOPBACK_ADDRESS = InetAddress.ofLiteral("127.0.0.1");

    private static final int BACKLOG = 50;
    private static final int DEFAULT_TLS_PORT = 443;
    private static final int READ_BOUND_MILLIS = (int) ClientWindow.WAIT.toMillis();

    private sealed interface Access permits Proxied, Plain, Tls {
        String label();
    }

    private record Proxied(String authority, LoopbackTls tls, SSLContext clientContext) implements Access {
        @Override
        public String label() {
            return "proxying";
        }
    }

    private record Plain() implements Access {
        @Override
        public String label() {
            return "plain loopback";
        }
    }

    private record Tls(LoopbackTls tls, SSLContext clientContext) implements Access {
        @Override
        public String label() {
            return "TLS loopback";
        }
    }

    private enum Lifecycle {
        RUNNING,
        CLOSED
    }

    private final Access access;
    private final Function<PeerRequest, PeerReply> responder;
    private final ServerSocket listener;
    private final ExecutorService workers = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("model-peer-worker-", 0).factory());
    private final Thread acceptor;
    private final Set<Thread> serving = ConcurrentHashMap.newKeySet();
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final Set<PeerGate> servedGates = ConcurrentHashMap.newKeySet();
    private final List<PeerRequest> requests = new CopyOnWriteArrayList<>();
    private final List<Throwable> responderFailures = new CopyOnWriteArrayList<>();
    private final List<Throwable> engineFailures = new CopyOnWriteArrayList<>();
    private final AtomicInteger gateTimeouts = new AtomicInteger();
    private final AtomicInteger interruptedParks = new AtomicInteger();
    private final AtomicInteger connections = new AtomicInteger();
    private final AtomicReference<Lifecycle> lifecycle = new AtomicReference<>(Lifecycle.RUNNING);

    private ModelPeer(Access access, ServerSocket listener, Function<PeerRequest, PeerReply> responder) {
        this.access = access;
        this.listener = listener;
        this.responder = responder;
        this.acceptor = Thread.ofPlatform().daemon().name("model-peer-acceptor").unstarted(this::accept);
    }

    public static ModelPeer proxying(URI origin, Function<PeerRequest, PeerReply> responder) {
        String host = origin.getHost();
        if (host == null) {
            throw new IllegalArgumentException("The origin has no host");
        }
        int port = origin.getPort() < 0 ? DEFAULT_TLS_PORT : origin.getPort();
        LoopbackTls tls = issue(() -> LoopbackTls.forHost(host));
        return start(new Proxied(host + ":" + port, tls, trusting(tls)), responder);
    }

    public static ModelPeer onLoopback(Function<PeerRequest, PeerReply> responder) {
        return start(new Plain(), responder);
    }

    public static ModelPeer onLoopbackWithTls(
            InetAddress certificateAddress, Function<PeerRequest, PeerReply> responder) {
        LoopbackTls tls = issue(() -> LoopbackTls.forAddress(certificateAddress));
        return start(new Tls(tls, trusting(tls)), responder);
    }

    /** Proxying access only. */
    public ProxyTarget proxyTarget() {
        if (access instanceof Proxied) {
            return new ProxyTarget(new InetSocketAddress(LOOPBACK_ADDRESS, listener.getLocalPort()));
        }
        throw unavailable("proxyTarget()");
    }

    /** A client context trusting this peer's certificate; proxying and TLS loopback access only. */
    public SSLContext tlsContext() {
        return switch (access) {
            case Proxied proxied -> proxied.clientContext();
            case Tls tls -> tls.clientContext();
            case Plain plain -> throw unavailable("tlsContext()");
        };
    }

    /** {@code scheme://127.0.0.1:<port>}; loopback access only. */
    public URI origin() {
        String scheme = switch (access) {
            case Plain plain -> "http";
            case Tls tls -> "https";
            case Proxied proxied -> throw unavailable("origin()");
        };
        return URI.create(scheme + "://" + LOOPBACK_ADDRESS.getHostAddress() + ":" + listener.getLocalPort());
    }

    /** Completed requests in record order; an immutable copy. */
    public List<PeerRequest> requests() {
        return List.copyOf(requests);
    }

    /** Accepted TCP connections, including those closed before proxy tunnel validation. */
    public int connectionCount() {
        return connections.get();
    }

    /**
     * Closes the listener and every accepted socket, then waits for the serving threads to leave on their own, all
     * within one {@link ClientWindow#WAIT}. They are never interrupted: an interrupt that lands while a thread is
     * loading a class breaks the class loader for the whole test JVM. An interrupt of the closing thread does not
     * skip the shutdown; it is restored and reported. Idempotent.
     */
    @Override
    public void close() {
        if (!lifecycle.compareAndSet(Lifecycle.RUNNING, Lifecycle.CLOSED)) {
            return;
        }
        long deadline = System.nanoTime() + ClientWindow.WAIT.toNanos();
        List<String> problems = new ArrayList<>();
        @Nullable InterruptedException interrupted = null;
        closeQuietly(listener);
        try {
            acceptor.join(Duration.ofNanos(Math.max(0, deadline - System.nanoTime())));
        } catch (InterruptedException interruption) {
            interrupted = interruption;
        }
        open.forEach(ModelPeer::closeQuietly);
        servedGates.forEach(PeerGate::open);
        workers.shutdown();
        boolean stopped = false;
        try {
            stopped = workers.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interruption) {
            interrupted = interruption;
        }
        if (interrupted != null) {
            Thread.currentThread().interrupt();
            problems.add("Interrupted while stopping the model peer");
        }
        if (acceptor.isAlive() || !stopped) {
            problems.add("Model peer did not stop within the budget; still running: "
                    + (acceptor.isAlive() ? acceptor.getName() + " " : "")
                    + serving.stream().map(Thread::getName).toList());
        }
        if (!responderFailures.isEmpty()) {
            problems.add(
                    "The responder failed " + responderFailures.size() + " time(s)" + described(responderFailures));
        }
        if (!engineFailures.isEmpty()) {
            problems.add("The peer engine failed " + engineFailures.size() + " time(s)" + described(engineFailures));
        }
        if (gateTimeouts.get() > 0) {
            problems.add(gateTimeouts.get() + " exchange(s) timed out waiting for a gate");
        }
        if (interruptedParks.get() > 0) {
            problems.add(interruptedParks.get() + " exchange(s) were interrupted while parked at a gate");
        }
        if (!problems.isEmpty()) {
            AssertionError failure = new AssertionError(String.join("; ", problems), interrupted);
            responderFailures.forEach(failure::addSuppressed);
            engineFailures.forEach(failure::addSuppressed);
            throw failure;
        }
    }

    private static String described(List<Throwable> failures) {
        return failures.stream()
                .map(failure -> "\n  " + failure.getClass().getSimpleName() + ": " + failure.getMessage())
                .collect(Collectors.joining());
    }

    private static ModelPeer start(Access access, Function<PeerRequest, PeerReply> responder) {
        ServerSocket listener;
        try {
            listener = new ServerSocket(0, BACKLOG, LOOPBACK_ADDRESS);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not bind the model peer", failure);
        }
        try {
            listener.setSoTimeout(READ_BOUND_MILLIS);
        } catch (IOException failure) {
            closeQuietly(listener);
            throw new UncheckedIOException("Could not bound the model peer accept wait", failure);
        }
        ModelPeer peer = new ModelPeer(access, listener, responder);
        try {
            peer.acceptor.start();
            return peer;
        } catch (RuntimeException | Error failure) {
            peer.workers.shutdown();
            closeQuietly(listener);
            throw failure;
        }
    }

    private interface Issuance {
        LoopbackTls issue() throws GeneralSecurityException, IOException;
    }

    private static LoopbackTls issue(Issuance issuance) {
        try {
            return issuance.issue();
        } catch (GeneralSecurityException | IOException failure) {
            throw new IllegalStateException("Could not issue the model peer certificate", failure);
        }
    }

    private static SSLContext trusting(LoopbackTls tls) {
        try {
            return tls.clientContext();
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Could not build the client context", failure);
        }
    }

    private IllegalStateException unavailable(String operation) {
        return new IllegalStateException(operation + " is not available on " + access.label() + " access");
    }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Socket socket = listener.accept();
                int connection = connections.incrementAndGet();
                open.add(socket);
                if (lifecycle.get() == Lifecycle.CLOSED) {
                    open.remove(socket);
                    closeQuietly(socket);
                    return;
                }
                try {
                    workers.execute(() -> serve(socket, connection));
                } catch (RejectedExecutionException closing) {
                    open.remove(socket);
                    closeQuietly(socket);
                }
            } catch (SocketTimeoutException idle) {
                continue;
            } catch (IOException failure) {
                if (!listener.isClosed()) {
                    engineFailures.add(failure);
                }
                return;
            } catch (RuntimeException | Error failure) {
                engineFailures.add(failure);
                return;
            }
        }
    }

    private void serve(Socket socket, int connection) {
        serving.add(Thread.currentThread());
        try {
            socket.setSoTimeout(READ_BOUND_MILLIS);
            switch (access) {
                case Plain plain -> exchange(socket.getInputStream(), socket.getOutputStream(), connection);
                case Tls tls -> serveSecured(socket, tls.tls().serverContext(), connection);
                case Proxied proxied -> {
                    tunnel(socket, proxied.authority());
                    serveSecured(socket, proxied.tls().serverContext(), connection);
                }
            }
        } catch (IOException connectionFault) {
            // A client that left, an oversize request or a refused handshake ends only this connection.
        } catch (RuntimeException | Error engineFault) {
            engineFailures.add(engineFault);
        } finally {
            open.remove(socket);
            closeQuietly(socket);
            serving.remove(Thread.currentThread());
        }
    }

    private static void tunnel(Socket socket, String authority) throws IOException {
        String head = PeerWire.readHead(socket.getInputStream());
        if (head == null || !PeerWire.isConnectTo(head, authority)) {
            throw new IOException("Unexpected tunnel request");
        }
        OutputStream raw = socket.getOutputStream();
        raw.write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(US_ASCII));
        raw.flush();
    }

    private void serveSecured(Socket socket, SSLContext serverContext, int connection) throws IOException {
        SSLSocket secured = (SSLSocket)
                serverContext.getSocketFactory().createSocket(socket, new ByteArrayInputStream(new byte[0]), false);
        try {
            exchange(secured.getInputStream(), secured.getOutputStream(), connection);
        } finally {
            closeQuietly(secured);
        }
    }

    private void exchange(InputStream rawIn, OutputStream out, int connection) throws IOException {
        InputStream in = new BufferedInputStream(rawIn);
        while (true) {
            PeerRequest request = PeerWire.readRequest(in, out, connection);
            if (request == null) {
                return;
            }
            requests.add(request);
            switch (reply(request)) {
                case Drop drop -> {
                    return;
                }
                case Respond respond -> {
                    PeerWire.deliver(out, in, PeerWire.Delivery.closing(respond), this::parkAtGate);
                    return;
                }
                case KeepOpenRespond keepOpen ->
                    PeerWire.deliver(out, in, PeerWire.Delivery.keepingOpen(keepOpen), this::parkAtGate);
            }
        }
    }

    private PeerReply reply(PeerRequest request) {
        try {
            @Nullable PeerReply reply = responder.apply(request);
            if (reply != null) {
                return reply;
            }
            responderFailures.add(new IllegalStateException("The responder returned no reply for " + request));
        } catch (RuntimeException | Error failure) {
            responderFailures.add(failure);
        }
        return PeerReply.status(500, "{\"error\":{\"message\":\"The scripted responder failed.\"}}");
    }

    private PeerGate.Parking parkAtGate(PeerGate gate) {
        servedGates.add(gate);
        if (lifecycle.get() == Lifecycle.CLOSED) {
            gate.open();
        }
        PeerGate.Parking parking = gate.park();
        switch (parking) {
            case OPENED -> {}
            case TIMED_OUT -> gateTimeouts.incrementAndGet();
            case INTERRUPTED -> interruptedParks.incrementAndGet();
        }
        return parking;
    }

    private static void closeQuietly(AutoCloseable resource) {
        try {
            resource.close();
        } catch (Exception ignored) {
            // the peer closes connections it no longer needs; the client may already have left
        }
    }
}
