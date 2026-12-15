package org.libprunus.ai.http;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class CredentialHandoff {
    private final CountDownLatch writtenOrClosed = new CountDownLatch(1);

    void resolved() {
        writtenOrClosed.countDown();
    }

    void await(HttpExchange exchange, SubmissionWindow window) {
        try {
            if (!writtenOrClosed.await(SubmissionWindow.nanos(window.remaining().total()), TimeUnit.NANOSECONDS)) {
                exchange.close();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            exchange.close();
        }
    }
}
