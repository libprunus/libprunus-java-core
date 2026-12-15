package org.libprunus.ai.openai.responses.fixture

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.LongSupplier
import org.libprunus.ai.client.FrozenCall
import org.libprunus.ai.client.InputTokenCountResult
import org.libprunus.ai.client.ModelClient
import org.libprunus.ai.client.SendOptions
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.routing.FirstWriteFact

/** Counts the input tokens of a frozen call through the public client. */
final class InputTokenCountCalls {
    static final String COUNT_PATH = '/v1/responses/input_tokens'
    static final String CREATE_PATH = '/v1/responses'

    static InputTokenCountResult countOf(ModelClient client, FrozenCall call, Map options = [:]) {
        client.countInputTokens(call, optionsOf(options))
    }

    static SendOptions optionsOf(Map options = [:]) {
        def builder = SendOptions.builder()
            .window(options.window ?: ControlledWindow.starting(ClientWindow.WAIT, { 0L } as LongSupplier))
        if (options.attempt) {
            builder.attempt(options.attempt)
        }
        if (options.cancellation) {
            builder.cancellation(options.cancellation)
        }
        if (options.capacity) {
            builder.capacity(options.capacity)
        }
        builder.build()
    }

    static SendOptions.Attempt attemptOf(ExchangeId exchange, SendOptions.Start decision, AtomicInteger consumed) {
        [exchange: { exchange }, consume: { consumed.incrementAndGet(); decision }] as SendOptions.Attempt
    }

    static Optional<FirstWriteFact> lateFirstWriteOf(InputTokenCountResult result) {
        result.lateFirstWrite().toCompletableFuture().get(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS)
    }
}
