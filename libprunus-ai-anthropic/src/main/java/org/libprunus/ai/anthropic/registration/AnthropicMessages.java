package org.libprunus.ai.anthropic.registration;

import org.libprunus.ai.anthropic.messages.MessagesProtocol;
import org.libprunus.ai.protocol.ProtocolProvider;

public final class AnthropicMessages {
    private AnthropicMessages() {}

    public static ProtocolProvider protocols() {
        return new MessagesProtocol();
    }
}
