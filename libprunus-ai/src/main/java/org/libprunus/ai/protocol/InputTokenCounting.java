package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import java.util.Set;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.outcome.InputTokenCountOutcome;
import org.libprunus.ai.outcome.ObservationProblem;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.json.JsonNumber;

/** Implemented by an ordinary projection whose route can count input tokens. */
@NotApi
public interface InputTokenCounting {

    /** Projects the registered count request from the frozen generation, preserving its model and ordered inputs. */
    @NotApi
    SingleCallProjection.Encoding projectCount(SingleCallProjection.Encoding.Encoded generation);

    @NotApi
    Reader openCountReader(ReceptionLimits limits);

    /** Checks integrality without expanding the exponent or narrowing the original numeral. */
    @NotApi
    static boolean isInteger(JsonNumber number) {
        String literal = number.literal();
        int length = literal.length();
        int index = literal.charAt(0) == '-' ? 1 : 0;
        boolean fraction = false;
        boolean zero = true;
        int places = 0;
        int trailingZeros = 0;
        while (index < length) {
            char digit = literal.charAt(index++);
            if (digit == 'e' || digit == 'E') {
                break;
            }
            if (digit == '.') {
                fraction = true;
                continue;
            }
            if (fraction) {
                places++;
            }
            if (digit == '0') {
                trailingZeros++;
            } else {
                zero = false;
                trailingZeros = 0;
            }
        }
        if (zero) {
            return true;
        }
        long exponent = 0;
        if (index < length) {
            boolean negative = literal.charAt(index) == '-';
            if (negative || literal.charAt(index) == '+') {
                index++;
            }
            long beyond = (long) length + 1;
            while (index < length) {
                exponent = Math.min(beyond, exponent * 10 + (literal.charAt(index++) - '0'));
            }
            if (negative) {
                exponent = -exponent;
            }
        }
        return exponent >= (long) places - trailingZeros;
    }

    @NotApi
    interface Reader extends TransportExchange.ResponseSink {

        /** Called only for a normally completed, verified original reception. */
        Decoded finish(TransportSubmission.OriginalAttempt original, TransportExchange.Received received);
    }

    @NotApi
    record Decoded(
            InputTokenCountOutcome.Reply outcome, Optional<String> providerCode, Set<ObservationProblem> problems) {
        public Decoded {
            require(outcome, "count reply", DEFAULT);
            require(providerCode, "provider code", DEFAULT);
            problems = DEFAULT.copyOf(require(problems, "observation problems", DEFAULT), "observation problems");
        }
    }
}
