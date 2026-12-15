package org.libprunus.ai.client.fixture;

public record PeerRoute(PeerMethod method, String path) {
    public static PeerRoute get(String path) {
        return new PeerRoute(PeerMethod.GET, path);
    }

    public static PeerRoute post(String path) {
        return new PeerRoute(PeerMethod.POST, path);
    }

    public static PeerRoute delete(String path) {
        return new PeerRoute(PeerMethod.DELETE, path);
    }
}
