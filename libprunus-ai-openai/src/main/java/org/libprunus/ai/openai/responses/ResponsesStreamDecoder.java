package org.libprunus.ai.openai.responses;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;
import org.libprunus.ai.openai.responses.ResponsesUsage.SearchBilling;
import org.libprunus.ai.outcome.OriginalObservations;
import org.libprunus.ai.outcome.SearchObservation;
import org.libprunus.ai.protocol.CompiledBlockProjection;
import org.libprunus.ai.protocol.DecodingExchange;
import org.libprunus.ai.protocol.SingleCallDecoder;

final class ResponsesStreamDecoder extends ResponsesDecoder implements SingleCallDecoder.Streaming {
    ResponsesStreamDecoder(
            DecodingExchange exchange,
            CompiledBlockProjection projection,
            String remoteModel,
            SearchBilling searchBilling) {
        super(exchange, projection, remoteModel, searchBilling);
    }

    @Override
    public void observe(
            Optional<Consumer<String>> text, Runnable stopPreview, Optional<ObjIntConsumer<SearchObservation>> search) {
        super.observe(text, stopPreview, search);
    }

    @Override
    public OriginalObservations.Partial partial() {
        return super.partial();
    }
}
