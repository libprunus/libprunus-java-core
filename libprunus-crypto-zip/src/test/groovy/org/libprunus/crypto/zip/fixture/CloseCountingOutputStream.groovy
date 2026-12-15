package org.libprunus.crypto.zip.fixture

final class CloseCountingOutputStream extends RecordingOutputStream {
    int closes
    IOException closeFailure

    @Override
    void close() {
        closes++
        super.close()
        if (closeFailure != null) {
            throw closeFailure
        }
    }
}
