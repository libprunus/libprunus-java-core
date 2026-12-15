package org.libprunus.ai.construction.decimal;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class DecimalValue {

    private DecimalValue() {}

    public static BigDecimal canonical(BigDecimal amount) {
        int scale = amount.scale();
        if (scale >= 0 || (long) scale - Integer.MIN_VALUE >= amount.precision() - 1L) {
            return amount.stripTrailingZeros();
        }
        BigDecimal coefficient = new BigDecimal(amount.unscaledValue()).stripTrailingZeros();
        long canonicalScale = (long) scale + coefficient.scale();
        return canonicalScale < Integer.MIN_VALUE
                ? amount.setScale(Integer.MIN_VALUE, RoundingMode.UNNECESSARY)
                : new BigDecimal(coefficient.unscaledValue(), (int) canonicalScale);
    }
}
