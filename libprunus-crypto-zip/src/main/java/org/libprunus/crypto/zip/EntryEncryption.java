package org.libprunus.crypto.zip;

import java.io.IOException;

/** One entry's encryption: a fresh instance per entry, closed when the entry is done. */
sealed interface EntryEncryption extends AutoCloseable permits AesEntryEncryption, ZipCryptoEncryption {

    int versionNeeded();

    int method();

    byte[] extraField();

    boolean storesCrc();

    void writePrefix(ZipRecords sink) throws IOException;

    /** Encrypts in place; the bytes of consecutive calls form one continuous stream. */
    void encrypt(byte[] data, int offset, int length);

    void writeSuffix(ZipRecords sink) throws IOException;

    @Override
    void close();
}
