package org.libprunus.json;

import org.libprunus.core.bytes.Bytes;

public final class Sha256Sink {

    private final Sha256Accumulator accumulator;

    private Sha256Sink(Sha256Accumulator accumulator) {
        this.accumulator = accumulator;
    }

    public static Sha256Sink open() {
        return new Sha256Sink(new Sha256Accumulator());
    }

    Utf8Sink bindOutput() {
        accumulator.bindOutput();
        return accumulator;
    }

    public Bytes finish() {
        return accumulator.finish();
    }
}
