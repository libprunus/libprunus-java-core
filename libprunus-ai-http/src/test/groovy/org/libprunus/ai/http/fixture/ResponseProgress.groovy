package org.libprunus.ai.http.fixture

import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget

import java.util.concurrent.Callable
import org.libprunus.ai.protocol.TransportExchange

final class ResponseProgress {
    static Map snapshot(TransportExchange exchange) {
        withinBudget('response staging and receive ledger', {
            synchronized (exchange) {
                def consumer = exchange.@consumer
                def ledger = consumer.boundary()
                def pause = consumer.@pause
                [staged: pause?.bufferedBytes() ?: 0, wire: ledger?.wireBytesAdmitted(),
                    decoded: ledger?.decodedBytesAdmitted(), records: ledger?.recordsAdmitted(),
                    retained: ledger?.retainedDecodedBytes()]
            }
        } as Callable<Map>)
    }
}
