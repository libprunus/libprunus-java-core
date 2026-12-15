package org.libprunus.ai.cost;

public enum RateUnit {
    ONE(0),
    THOUSAND(3),
    MILLION(6);

    private final int decimalPlaces;

    RateUnit(int decimalPlaces) {
        this.decimalPlaces = decimalPlaces;
    }

    int decimalPlaces() {
        return decimalPlaces;
    }
}
