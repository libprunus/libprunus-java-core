package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.nio.CharBuffer;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.bytes.Bytes;

public record RunInstructions(Bytes utf8) {

    public RunInstructions {
        require(utf8, "run instruction bytes", DEFAULT, PLURAL);
        DEFAULT.requireNonempty(utf8.size() != 0, "run instructions");
        var decoder = StandardCharsets.UTF_8.newDecoder();
        var input = utf8.asReadOnlyBuffer();
        var scratch = CharBuffer.allocate(Math.min(utf8.size(), 1_024));
        CoderResult status;
        do {
            status = decoder.decode(input, scratch, true);
            scratch.clear();
        } while (status.isOverflow());
        if (status.isError()) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "run instructions",
                    new IllegalArgumentException("Run instructions must contain valid UTF-8"));
        }
        decoder.flush(scratch);
    }
}
