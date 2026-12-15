package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Locale;
import java.util.regex.Pattern;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public record MediaType(String mime) {

    private static final Pattern TYPE =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]{0,126}/[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]{0,126}");

    public MediaType {
        if (!TYPE.matcher(require(mime, "media type", DEFAULT)).matches()) {
            throw RuleRefusal.refused(
                    RefusalRule.INVALID_INPUT, "media type", new IllegalArgumentException("Invalid media type"));
        }
        mime = mime.toLowerCase(Locale.ROOT);
    }
}
