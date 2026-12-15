package org.libprunus.ai.protocol;

import org.libprunus.core.annotation.NotApi;

@NotApi
@FunctionalInterface
public interface ProtocolDecoderFactory {

    ProtocolDecoder open(DecodingExchange exchange);
}
