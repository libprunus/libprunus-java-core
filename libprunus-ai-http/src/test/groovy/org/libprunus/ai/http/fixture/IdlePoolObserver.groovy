package org.libprunus.ai.http.fixture

import static org.libprunus.ai.http.fixture.TransportTestWait.await

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import java.util.concurrent.CompletableFuture
import org.apache.hc.client5.http.HttpRoute
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManager
import org.apache.hc.core5.http.HttpHost
import org.slf4j.LoggerFactory

final class IdlePoolObserver extends AppenderBase<ILoggingEvent> implements AutoCloseable {
    private final Logger logger = (Logger) LoggerFactory.getLogger(PoolingAsyncClientConnectionManager)
    private final CompletableFuture<String> releasedEndpoint = new CompletableFuture<>()
    private final String routePrefix

    IdlePoolObserver(URI origin) {
        routePrefix = "[route: ${new HttpRoute(HttpHost.create(origin))}]"
        context = logger.loggerContext
        start()
        logger.addAppender(this)
    }

    String awaitIdle() {
        await(releasedEndpoint, 'connection to become idle in the pool')
    }

    // HttpClient 5.6.5 logs pool availability after exchange completion in PoolingAsyncClientConnectionManager.release.
    @Override
    protected void append(ILoggingEvent event) {
        if (event.message == '{} connection released {}') {
            String stats = event.argumentArray[1]
            if (stats.startsWith(routePrefix) && stats.contains('[total available: 1; route allocated: 1 of ')) {
                releasedEndpoint.complete(event.argumentArray[0].toString())
            }
        }
    }

    @Override
    void close() {
        logger.detachAppender(this)
        stop()
    }
}
