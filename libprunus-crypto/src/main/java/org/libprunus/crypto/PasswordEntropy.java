package org.libprunus.crypto;

import static org.libprunus.crypto.PasswordGenerator.SECURITY_FLOOR_BITS;

import java.math.BigInteger;

record PasswordEntropy(BigInteger alphabetSize) {
    int shortestLengthWithin(int maximumLength) {
        int floorLogarithm = alphabetSize.bitLength() - 1;
        int lower = Math.ceilDiv(SECURITY_FLOOR_BITS, ceilingLogarithm(floorLogarithm));
        int upper = Math.min(maximumLength, Math.ceilDiv(SECURITY_FLOOR_BITS, floorLogarithm));
        if (lower > upper || !reachesAt(upper)) {
            return 0;
        }
        while (lower < upper) {
            int middle = lower + (upper - lower) / 2;
            if (reachesAt(middle)) {
                upper = middle;
            } else {
                lower = middle + 1;
            }
        }
        return lower;
    }

    boolean reachesAt(int length) {
        int floorLogarithm = alphabetSize.bitLength() - 1;
        if ((long) floorLogarithm * length >= SECURITY_FLOOR_BITS) {
            return true;
        }
        if ((long) ceilingLogarithm(floorLogarithm) * length <= SECURITY_FLOOR_BITS) {
            return false;
        }
        return alphabetSize.pow(length).bitLength() > SECURITY_FLOOR_BITS;
    }

    private int ceilingLogarithm(int floorLogarithm) {
        return alphabetSize.getLowestSetBit() == floorLogarithm ? floorLogarithm : floorLogarithm + 1;
    }
}
