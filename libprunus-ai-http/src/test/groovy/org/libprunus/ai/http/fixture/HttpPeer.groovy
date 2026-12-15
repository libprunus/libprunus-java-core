package org.libprunus.ai.http.fixture

import static java.nio.charset.StandardCharsets.ISO_8859_1
import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.stopWorkers

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import org.libprunus.ai.client.fixture.ModelPeer

final class HttpPeer implements AutoCloseable {
    static final InetAddress LOOPBACK = ModelPeer.LOOPBACK_ADDRESS
    static final String CHUNKED_RESPONSE_HEAD = 'HTTP/1.1 200 Test\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n'

    private final ServerSocket listener
    private final String scheme
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet()
    private final def workers = Executors.newVirtualThreadPerTaskExecutor()
    private final List<Future<?>> connections = new CopyOnWriteArrayList<>()
    private final Queue<Closure> replies = new ConcurrentLinkedQueue<>()
    final AtomicInteger bytesSeen = new AtomicInteger()
    final List<Request> requests = new CopyOnWriteArrayList<>()
    final AtomicInteger tlsAttempts = new AtomicInteger()
    private Future<?> acceptor

    HttpPeer() {
        this(true)
    }

    private HttpPeer(boolean acceptImmediately) {
        this(new ServerSocket(0, 16, LOOPBACK), 'http', acceptImmediately)
    }

    private HttpPeer(ServerSocket listener, String scheme, boolean acceptImmediately) {
        this.listener = listener
        this.scheme = scheme
        try {
            listener.soTimeout = BUDGET.toMillis().intValue()
            if (acceptImmediately) {
                startAccepting()
            }
        } catch (Throwable failure) {
            try {
                listener.close()
            } finally {
                stopWorkers(workers)
            }
            throw failure
        }
    }

    static HttpPeer deferredAccept() {
        new HttpPeer(false)
    }

    static HttpPeer tls(SSLContext context) {
        new HttpPeer(context.serverSocketFactory.createServerSocket(0, 16, LOOPBACK), 'https', true)
    }

    void startAccepting() {
        if (acceptor != null || listener.closed) {
            throw new IllegalStateException('Loopback acceptor already started or closed')
        }
        acceptor = workers.submit(this::acceptConnections as Runnable)
    }

    URI origin() {
        URI.create("${scheme}://${LOOPBACK.hostAddress}:${listener.localPort}")
    }

    int port() {
        listener.localPort
    }

    void reply(String rawResponse) {
        replies.add { OutputStream output -> output.write(rawResponse.getBytes(ISO_8859_1)) }
    }

    void reply(Closure script) {
        replies.add(script)
    }

    void dropResponse() {
        replies.add { OutputStream ignored -> false }
    }

    static String response(int status, String fields = '', String body = '{}', boolean keepAlive = false) {
        "HTTP/1.1 ${status} Test\r\n${fields}Content-Length: ${body.getBytes(ISO_8859_1).length}\r\n" +
            (keepAlive ? '' : 'Connection: close\r\n') + "\r\n${body}"
    }

    static String contentHead(int length, boolean keepAlive = false) {
        def connectionHeader = keepAlive ? '' : 'Connection: close\r\n'
        "HTTP/1.1 200 Test\r\nContent-Length: ${length}\r\n${connectionHeader}\r\n"
    }

    static String chunk(String body) {
        "${Integer.toHexString(body.length())}\r\n${body}\r\n"
    }

    static void write(OutputStream output, String data) {
        output.write(data.getBytes(ISO_8859_1))
        output.flush()
    }

    private void acceptConnections() {
        int connectionsAccepted = 0
        while (!listener.closed) {
            Socket socket
            try {
                socket = listener.accept()
            } catch (SocketTimeoutException expired) {
                return
            } catch (SocketException failure) {
                if (!listener.closed) {
                    throw failure
                }
                return
            }
            sockets.add(socket)
            int connectionNumber = ++connectionsAccepted
            connections.add(workers.submit({ serve(socket, connectionNumber) } as Runnable))
        }
    }

    private void serve(Socket socket, int connectionNumber) {
        socket.withCloseable {
            socket.soTimeout = BUDGET.toMillis().intValue()
            if (socket instanceof SSLSocket) {
                tlsAttempts.incrementAndGet()
                try {
                    socket.startHandshake()
                } catch (SSLException ignored) {
                    return
                }
            }
            def input = new BufferedInputStream(socket.inputStream)
            while (!socket.closed) {
                String start = line(input)
                if (start == null) {
                    return
                }
                List<String> fields = []
                String field = line(input)
                while (field != null && !field.isEmpty()) {
                    fields.add(field)
                    field = line(input)
                }
                if (field == null) {
                    return
                }

                String length = fields.find { it.regionMatches(true, 0, 'Content-Length:', 0, 15) }
                int size = length == null ? 0 : Integer.parseInt(length.substring(15).trim())
                byte[] body = input.readNBytes(size)
                bytesSeen.addAndGet(body.length)
                if (body.length != size) {
                    return
                }
                requests.add(new Request(connectionNumber, start, List.copyOf(fields), body))

                def reply = replies.poll()
                if (reply == null || reply.call(socket.outputStream) == false) {
                    return
                }
                socket.outputStream.flush()
            }
        }
    }

    private String line(InputStream input) {
        def text = new ByteArrayOutputStream()
        int value
        while ((value = input.read()) != -1) {
            bytesSeen.incrementAndGet()
            if (value == 10) {
                return text.toString(ISO_8859_1).replaceFirst('\\r$', '')
            }
            text.write(value)
        }
        null
    }

    void drain() {
        long deadline = System.nanoTime() + BUDGET.toNanos()
        listener.close()
        awaitAcceptor(deadline)
        joinConnections(deadline)
    }

    @Override
    void close() {
        long deadline = System.nanoTime() + BUDGET.toNanos()
        try {
            listener.close()
            awaitAcceptor(deadline)
        } finally {
            try {
                sockets.each { it.close() }
            } finally {
                stopWorkers(workers, remaining(deadline))
            }
        }
        joinConnections(deadline)
    }

    private void awaitAcceptor(long deadline) {
        if (acceptor != null) {
            await(acceptor, 'loopback acceptor to stop', remaining(deadline))
        }
    }

    private void joinConnections(long deadline) {
        connections.each { Future<?> connectionTask ->
            try {
                await(connectionTask, 'loopback connection to close', remaining(deadline))
            } catch (ExecutionException failure) {
                if (!(failure.cause instanceof SocketException)) {
                    throw failure
                }
            }
        }
    }

    private static long remaining(long deadline) {
        Math.max(0L, deadline - System.nanoTime())
    }

    record Request(int connectionNumber, String start, List<String> fields, byte[] body) {
        List<String> values(String name) {
            String prefix = name + ':'
            fields.findAll { it.regionMatches(true, 0, prefix, 0, prefix.length()) }
                .collect { it.substring(prefix.length()).trim() }
        }
    }
}
