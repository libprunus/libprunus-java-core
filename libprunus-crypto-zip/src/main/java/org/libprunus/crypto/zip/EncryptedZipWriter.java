package org.libprunus.crypto.zip;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import org.libprunus.crypto.SecretText;

/**
 * Streams a password-protected zip to a target. The password is borrowed, not owned: close it after this writer.
 * A failure leaves the bytes already written unusable; the caller must discard what it wrote to the target.
 */
public final class EncryptedZipWriter implements AutoCloseable {
    private static final String FAILED_MESSAGE = "The zip writer has failed";
    private static final String CLOSED_MESSAGE = "The zip writer has been closed";
    private static final String ASCII_PASSWORD_MESSAGE = "A ZipCrypto password must be ASCII";
    private static final String EMPTY_PASSWORD_MESSAGE = "A zip password must not be empty";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int CHUNK_BYTES = 8192;

    private enum State {
        OPEN,
        FAILED,
        CLOSED
    }

    private final ZipRecords sink;
    private final SecretText password;
    private final ZipEncryption encryption;
    private final EntryNames entryNames = new EntryNames();
    private final List<CentralEntry> entries = new ArrayList<>();
    // The first half receives the content, the second half the deflater's output; the two never overlap.
    private final byte[] buffer = new byte[2 * CHUNK_BYTES];
    private State state = State.OPEN;

    private EncryptedZipWriter(OutputStream target, SecretText password, ZipEncryption encryption) {
        this.sink = new ZipRecords(target);
        this.password = password;
        this.encryption = encryption;
    }

    public static EncryptedZipWriter open(OutputStream target, SecretText password, ZipEncryption encryption) {
        requireAcceptable(password.length() > 0, EMPTY_PASSWORD_MESSAGE);
        switch (encryption) {
            case AES_256 ->
                requireAcceptable(
                        password.reveal(AesEntryEncryption::isWellFormed),
                        AesEntryEncryption.WELL_FORMED_PASSWORD_MESSAGE);
            case ZIP_CRYPTO -> requireAcceptable(password.reveal(ZipCryptoEncryption::isAscii), ASCII_PASSWORD_MESSAGE);
        }
        return new EncryptedZipWriter(target, password, encryption);
    }

    /** Reads the content to its end without closing it. */
    public void add(String name, LocalDateTime modified, InputStream content) throws IOException {
        switch (state) {
            case OPEN -> {}
            case FAILED -> throw new IllegalStateException(FAILED_MESSAGE);
            case CLOSED -> throw new IllegalStateException(CLOSED_MESSAGE);
        }
        DosTime dosTime = DosTime.of(modified);
        byte[] nameBytes = entryNames.admit(name);
        try {
            entries.add(writeEntry(nameBytes, dosTime, content));
        } catch (Throwable failure) {
            state = State.FAILED;
            throw failure;
        }
    }

    @Override
    public void close() throws IOException {
        State previous = state;
        state = State.CLOSED;
        switch (previous) {
            case OPEN -> {
                try (sink) {
                    sink.writeCentralDirectory(entries);
                }
            }
            case FAILED -> sink.close();
            case CLOSED -> {}
        }
    }

    private CentralEntry writeEntry(byte[] nameBytes, DosTime dosTime, InputStream content) throws IOException {
        long headerOffset = sink.position();
        try (EntryEncryption entryEncryption = startEncryption(dosTime)) {
            sink.writeLocalHeader(entryEncryption, dosTime, nameBytes);
            long dataStart = sink.position();
            entryEncryption.writePrefix(sink);
            CRC32 crc = new CRC32();
            long uncompressedSize = compressAndEncrypt(content, entryEncryption, crc);
            entryEncryption.writeSuffix(sink);
            CentralEntry entry = CentralEntry.builder(nameBytes, dosTime)
                    .encryption(entryEncryption)
                    .crc(entryEncryption.storesCrc() ? crc.getValue() : 0L)
                    .compressedSize(sink.position() - dataStart)
                    .uncompressedSize(uncompressedSize)
                    .headerOffset(headerOffset)
                    .build();
            sink.writeDataDescriptor(entry);
            return entry;
        }
    }

    private EntryEncryption startEncryption(DosTime dosTime) {
        return switch (encryption) {
            case AES_256 -> password.reveal(characters -> AesEntryEncryption.start(characters, RANDOM));
            case ZIP_CRYPTO ->
                password.reveal(characters -> new ZipCryptoEncryption(characters, RANDOM, dosTime.time()));
        };
    }

    private long compressAndEncrypt(InputStream content, EntryEncryption entryEncryption, CRC32 crc)
            throws IOException {
        boolean storesCrc = entryEncryption.storesCrc();
        long uncompressedSize = 0;
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        try {
            int read;
            while ((read = content.read(buffer, 0, CHUNK_BYTES)) >= 0) {
                uncompressedSize += read;
                if (storesCrc) {
                    crc.update(buffer, 0, read);
                }
                deflater.setInput(buffer, 0, read);
                while (!deflater.needsInput()) {
                    emit(deflater.deflate(buffer, CHUNK_BYTES, CHUNK_BYTES), entryEncryption);
                }
            }
            deflater.finish();
            while (!deflater.finished()) {
                emit(deflater.deflate(buffer, CHUNK_BYTES, CHUNK_BYTES), entryEncryption);
            }
        } finally {
            deflater.end();
        }
        return uncompressedSize;
    }

    private static void requireAcceptable(boolean acceptable, String message) {
        if (!acceptable) {
            throw new IllegalArgumentException(message);
        }
    }

    private void emit(int length, EntryEncryption entryEncryption) throws IOException {
        entryEncryption.encrypt(buffer, CHUNK_BYTES, length);
        sink.write(buffer, CHUNK_BYTES, length);
    }
}
