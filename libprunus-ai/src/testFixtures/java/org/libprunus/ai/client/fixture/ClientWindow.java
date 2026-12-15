package org.libprunus.ai.client.fixture;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.clock.fixture.ControlledWindow;

public final class ClientWindow {
    public static final Duration WAIT = Duration.ofSeconds(10);
    public static final Duration NEGATIVE_WAIT = WAIT.dividedBy(20);
    private final AtomicLong elapsed = new AtomicLong();
    private final CallWindow window = ControlledWindow.starting(WAIT, elapsed::get);

    public CallWindow original() {
        return window;
    }

    public void expire() {
        elapsed.set(WAIT.toNanos());
    }
}
