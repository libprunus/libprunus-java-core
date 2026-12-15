package org.libprunus.ai.client.fixture;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Ordered replies as a responder function. A request takes the reply queued for its route first, then the next
 * reply of the route-less queue; otherwise it is answered 500 and remembered. A request whose method is not a
 * {@link PeerMethod} has no route. Thread-safe.
 */
public final class PeerScript implements Function<PeerRequest, PeerReply> {
    private final Queue<PeerReply> anyRoute = new ConcurrentLinkedQueue<>();
    private final ConcurrentHashMap<PeerRoute, Queue<PeerReply>> routes = new ConcurrentHashMap<>();
    private final List<String> unscripted = new CopyOnWriteArrayList<>();

    /** The next request on any route. */
    public PeerScript then(PeerReply reply) {
        anyRoute.add(reply);
        return this;
    }

    /** The next request matching the route. */
    public PeerScript on(PeerRoute route, PeerReply reply) {
        routes.computeIfAbsent(route, ignored -> new ConcurrentLinkedQueue<>()).add(reply);
        return this;
    }

    @Override
    public PeerReply apply(PeerRequest request) {
        @Nullable PeerMethod method = PeerMethod.ofWire(request.method());
        @Nullable Queue<PeerReply> routed = method == null ? null : routes.get(new PeerRoute(method, request.path()));
        @Nullable PeerReply reply = routed == null ? null : routed.poll();
        if (reply == null) {
            reply = anyRoute.poll();
        }
        if (reply == null) {
            unscripted.add(request.method() + " " + request.path());
            return PeerReply.status(500, "{\"error\":{\"message\":\"No reply is scripted for this request.\"}}");
        }
        return reply;
    }

    /** Fails with an AssertionError naming each "METHOD path" that was answered 500 for lack of a reply. */
    public void requireNoUnscripted() {
        List<String> remembered = List.copyOf(unscripted);
        if (!remembered.isEmpty()) {
            throw new AssertionError("Requests answered 500 for lack of a scripted reply: " + remembered);
        }
    }
}
