package org.libprunus.ai.protocol;

import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

@NotApi
@FunctionalInterface
public interface ProtocolDecoder {

    void acceptRecord(Bytes completeRecord);
}
