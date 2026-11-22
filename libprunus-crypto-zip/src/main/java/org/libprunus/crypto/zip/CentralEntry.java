package org.libprunus.crypto.zip;

record CentralEntry(
        byte[] name,
        DosTime dosTime,
        int versionNeeded,
        int method,
        byte[] extraField,
        long crc,
        long compressedSize,
        long uncompressedSize,
        long headerOffset) {

    static Builder builder(byte[] name, DosTime dosTime) {
        return new Builder(name, dosTime);
    }

    static final class Builder {
        private final byte[] name;
        private final DosTime dosTime;
        private int versionNeeded;
        private int method;
        private byte[] extraField = new byte[0];
        private long crc;
        private long compressedSize;
        private long uncompressedSize;
        private long headerOffset;

        private Builder(byte[] name, DosTime dosTime) {
            this.name = name;
            this.dosTime = dosTime;
        }

        Builder encryption(EntryEncryption encryption) {
            versionNeeded = encryption.versionNeeded();
            method = encryption.method();
            extraField = encryption.extraField();
            return this;
        }

        Builder crc(long crc) {
            this.crc = crc;
            return this;
        }

        Builder compressedSize(long compressedSize) {
            this.compressedSize = compressedSize;
            return this;
        }

        Builder uncompressedSize(long uncompressedSize) {
            this.uncompressedSize = uncompressedSize;
            return this;
        }

        Builder headerOffset(long headerOffset) {
            this.headerOffset = headerOffset;
            return this;
        }

        CentralEntry build() {
            return new CentralEntry(
                    name,
                    dosTime,
                    versionNeeded,
                    method,
                    extraField,
                    crc,
                    compressedSize,
                    uncompressedSize,
                    headerOffset);
        }
    }
}
