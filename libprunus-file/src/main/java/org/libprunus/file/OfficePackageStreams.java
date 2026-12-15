package org.libprunus.file;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

final class OfficePackageStreams {
    private OfficePackageStreams() {}

    static InputStream nonClosing(InputStream source) {
        return new FilterInputStream(source) {
            @Override
            public void close() {}
        };
    }

    static void drain(InputStream input, byte[] buffer) throws IOException {
        while (input.read(buffer) >= 0) {}
    }
}
