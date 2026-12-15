package org.libprunus.ai.identity.region;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.routing.limits.RegionLimits;

public final class OriginalRegion {

    private static final String SUBJECT = "region";
    private static final String INVALID_REGION = "Invalid region";
    private static final BoundRefusal LENGTH =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.UTF16_LENGTH_LIMIT, INVALID_REGION);

    private OriginalRegion() {}

    public static String requireValid(String region, int maximumLength) {
        require(region, SUBJECT, DEFAULT);
        ConstructionBounds.requireLength(
                region.length(), SUBJECT, Math.min(maximumLength, RegionLimits.MAXIMUM_LENGTH), LENGTH);
        DEFAULT.requireCondition(hasOriginalAlphabet(region), SUBJECT, RefusalRule.INVALID_SYNTAX, INVALID_REGION);
        return region;
    }

    private static boolean hasOriginalAlphabet(String region) {
        for (int index = 0; index < region.length(); index++) {
            char unit = region.charAt(index);
            if (!(unit >= 'A' && unit <= 'Z'
                    || unit >= 'a' && unit <= 'z'
                    || unit >= '0' && unit <= '9'
                    || unit == '.'
                    || unit == '_'
                    || unit == '-')) {
                return false;
            }
        }
        return !region.isEmpty();
    }
}
