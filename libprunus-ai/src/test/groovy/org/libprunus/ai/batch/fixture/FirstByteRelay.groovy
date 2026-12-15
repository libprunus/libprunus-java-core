package org.libprunus.ai.batch.fixture

import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.ModelPeer

final class FirstByteRelay implements AutoCloseable {
    private static final int READ_BOUND_MILLIS = Math.toIntExact(ClientWindow.WAIT.toMillis())
    private static final int BUFFER_SIZE = 8192

    private enum Exchange { IDLE, AWAITING_REPLY }

    volatile Runnable onFirstByte = {}
    private final ServerSocket listener
    private final URI upstream
    private final List<Socket> sockets = new CopyOnWriteArrayList<>()
    private final List<Thread> workers = new CopyOnWriteArrayList<>()
    private final List<Throwable> failures = new CopyOnWriteArrayList<>()
    private final Thread acceptor

    FirstByteRelay(URI upstream) {
        this.upstream = upstream
        listener = new ServerSocket(0, 16, ModelPeer.LOOPBACK_ADDRESS)
        try {
            listener.soTimeout = READ_BOUND_MILLIS
            acceptor = Thread.ofPlatform().daemon().name('first-byte-relay-accept').start { acceptConnections() }
        } catch (Throwable failure) {
            listener.close()
            throw failure
        }
    }

    URI origin() {
        new URI('http', null, listener.inetAddress.hostAddress, listener.localPort, null, null, null)
    }

    private void acceptConnections() {
        try {
            while (!listener.closed) {
                Socket client
                try {
                    client = listener.accept()
                } catch (SocketTimeoutException idle) {
                    continue
                }
                sockets.add(client)
                client.soTimeout = READ_BOUND_MILLIS
                Socket target = new Socket()
                sockets.add(target)
                target.connect(new InetSocketAddress(upstream.host, upstream.port), READ_BOUND_MILLIS)
                target.soTimeout = READ_BOUND_MILLIS
                AtomicReference<Exchange> exchange = new AtomicReference<>(Exchange.IDLE)
                startWorker('first-byte-relay-request') { forwardRequestBytes(client, target, exchange) }
                startWorker('first-byte-relay-reply') { forwardReplyBytes(target, client, exchange) }
            }
        } catch (SocketException failure) {
            if (!listener.closed) {
                failures.add(failure)
            }
        } catch (Throwable failure) {
            failures.add(failure)
        }
    }

    private void startWorker(String name, Runnable body) {
        workers.add(Thread.ofVirtual().name(name).start(body))
    }

    private void forwardRequestBytes(Socket client, Socket target, AtomicReference<Exchange> exchange) {
        try {
            def input = client.inputStream
            def output = target.outputStream
            byte[] buffer = new byte[BUFFER_SIZE]
            int count = input.read(buffer)
            if (count >= 0) {
                onFirstByte.run()
            }
            while (count >= 0) {
                exchange.set(Exchange.AWAITING_REPLY)
                output.write(buffer, 0, count)
                output.flush()
                count = input.read(buffer)
            }
        } catch (SocketTimeoutException expired) {
            failures.add(new IllegalStateException("No request bytes within ${ClientWindow.WAIT}", expired))
        } catch (SocketException ended) {
        } catch (Throwable failure) {
            failures.add(failure)
        } finally {
            closeQuietly(client)
            closeQuietly(target)
        }
    }

    private void forwardReplyBytes(Socket target, Socket client, AtomicReference<Exchange> exchange) {
        try {
            def input = target.inputStream
            def output = client.outputStream
            byte[] buffer = new byte[BUFFER_SIZE]
            while (true) {
                int count
                try {
                    count = input.read(buffer)
                } catch (SocketTimeoutException timedOut) {
                    if (exchange.get() == Exchange.AWAITING_REPLY) {
                        failures.add(new IllegalStateException("No reply within ${ClientWindow.WAIT} after a request was forwarded", timedOut))
                        return
                    }
                    continue
                }
                if (count < 0) {
                    return
                }
                exchange.set(Exchange.IDLE)
                output.write(buffer, 0, count)
                output.flush()
            }
        } catch (SocketException ended) {
        } catch (Throwable failure) {
            failures.add(failure)
        } finally {
            closeQuietly(client)
            closeQuietly(target)
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close()
        } catch (IOException ignored) {
        }
    }

    @Override
    void close() {
        long deadline = System.nanoTime() + ClientWindow.WAIT.toNanos()
        listener.close()
        List<String> unfinished = []
        if (!joinBefore(acceptor, deadline)) {
            unfinished.add(acceptor.name)
        }
        sockets.each { closeQuietly(it) }
        workers.toList().each {
            if (!joinBefore(it, deadline)) {
                unfinished.add(it.name)
            }
        }
        assert failures.empty: failures*.toString()
        assert unfinished.empty: "First-byte relay threads did not finish within ${ClientWindow.WAIT}: ${unfinished}"
    }

    private static boolean joinBefore(Thread thread, long deadline) {
        thread.join(Duration.ofNanos(Math.max(0L, deadline - System.nanoTime())))
    }
}
