package org.libprunus.crypto.zip.fixture

import groovy.transform.CompileStatic

@CompileStatic
class FailingOutputStream extends OutputStream {
    private final int byteLimit
    private final Throwable failure
    int written
    int rejectedWrites
    boolean closed

    FailingOutputStream(int byteLimit, Throwable failure) {
        this.byteLimit = byteLimit
        this.failure = failure
    }

    @Override
    void write(int value) {
        accept(1)
    }

    @Override
    void write(byte[] buffer, int offset, int count) {
        accept(count)
    }

    @Override
    void close() {
        closed = true
    }

    private void accept(int count) {
        if (written + count > byteLimit) {
            rejectedWrites++
            throw failure
        }
        written += count
    }
}
