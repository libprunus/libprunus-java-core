package org.libprunus.ai.outcome;

public final class RetryDelayOriginal {

    private final String fieldValue;

    RetryDelayOriginal(String fieldValue) {
        this.fieldValue = fieldValue;
    }

    public String fieldValue() {
        return fieldValue;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof RetryDelayOriginal original && fieldValue.equals(original.fieldValue);
    }

    @Override
    public int hashCode() {
        return fieldValue.hashCode();
    }
}
