package org.libprunus.ai.routing;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.requireText;

import java.net.InetSocketAddress;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.diagnostic.TextValidation.TextRefusals;
import org.libprunus.ai.logging.RefusalRule;

public final class ProxyTarget {

    private static final String SUBJECT = "proxy target";
    private static final String INVALID_TARGET = "Invalid proxy target";
    private static final TextRefusals HOST_TEXT = TextRefusals.withMessage(DEFAULT::invalid, INVALID_TARGET);

    private final InetSocketAddress address;

    public ProxyTarget(InetSocketAddress address) {
        this(address, PROFILE);
    }

    public ProxyTarget(InetSocketAddress address, ConstructionBounds bounds) {
        require(address, SUBJECT, DEFAULT, INVALID_TARGET);
        requireBounds(bounds);
        requireValidTarget(address.getPort() != 0);
        String host = address.getHostString();
        requireText(host, bounds.proxyHostLength(), SUBJECT, HOST_TEXT);
        requireValidTarget(!host.isBlank() && host.codePoints().noneMatch(Character::isISOControl));
        this.address = address;
    }

    private static void requireValidTarget(boolean valid) {
        DEFAULT.requireCondition(valid, SUBJECT, RefusalRule.INVALID_INPUT, INVALID_TARGET);
    }

    public InetSocketAddress address() {
        return address;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ProxyTarget target && address.equals(target.address);
    }

    @Override
    public int hashCode() {
        return address.hashCode();
    }

    @Override
    public String toString() {
        return "ProxyTarget[address=" + address + "]";
    }
}
