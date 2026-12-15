package org.libprunus.ai.http.fixture

import static java.nio.channels.SelectionKey.OP_READ

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import org.apache.hc.core5.reactor.IOSession
import org.libprunus.ai.protocol.ProtocolTransport
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.wire.ReceiveBoundary

final class PeerReadEvents implements AutoCloseable {
    final CountDownLatch readDisabled = new CountDownLatch(1)
    final CountDownLatch readEnabled = new CountDownLatch(1)
    private final InetSocketAddress peer
    volatile Thread responseThread
    private volatile IOSession session
    private AtomicReference<IOSession> current
    private Observed installed
    private boolean closed

    PeerReadEvents(HttpPeer peer) {
        this.peer = new InetSocketAddress(HttpPeer.LOOPBACK, peer.port())
    }

    TransportExchange.ResponseSink observe(ProtocolTransport sender, TransportExchange.ResponseSink sink) {
        [
            head: { TransportExchange.ResponseHead head ->
                responseThread = Thread.currentThread()
                attach(sender)
                sink.head(head)
            },
            record: { ReceiveBoundary.ReceivedRecord record -> sink.record(record) }
        ] as TransportExchange.ResponseSink
    }

    private synchronized void attach(ProtocolTransport sender) {
        if (closed || installed != null) return
        def matches = []
        for (def client : sender.@assembly.@clients) {
            def reactor = client.getConnectionInitiator()
            for (def worker : reactor.@workers) {
                for (def key : worker.selector.keys()) {
                    def channel = key.attachment()
                    if (key.isValid() && channel instanceof IOSession && channel.remoteAddress == peer) {
                        matches.add(channel)
                    }
                }
            }
        }
        if (matches.size() != 1) throw new AssertionError('Expected one connected test peer')
        def channel = matches.first()
        AtomicReference<IOSession> reference = channel.@currentSessionRef
        IOSession original = reference.get()
        def observer = new Observed(original, this)
        if (!reference.compareAndSet(original, observer)) throw new AssertionError('Test peer changed')
        session = original
        current = reference
        installed = observer
    }

    boolean hasReadInterest() {
        def observed = session
        observed != null && (observed.eventMask & OP_READ) != 0
    }

    @Override
    synchronized void close() {
        closed = true
        if (installed != null) {
            current.compareAndSet(installed, session)
            installed = null
            current = null
        }
    }

    private static final class Observed implements IOSession {
        @Delegate(interfaces = false)
        private final IOSession target
        private final PeerReadEvents owner

        Observed(IOSession target, PeerReadEvents owner) {
            this.target = target
            this.owner = owner
        }

        @Override
        void setEvent(int op) {
            target.setEvent(op)
            if (op == OP_READ) owner.readEnabled.countDown()
        }

        @Override
        void clearEvent(int op) {
            target.clearEvent(op)
            if (op == OP_READ) owner.readDisabled.countDown()
        }
    }
}
