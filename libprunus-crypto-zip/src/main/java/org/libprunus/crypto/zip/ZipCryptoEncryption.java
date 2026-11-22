package org.libprunus.crypto.zip;

import java.io.IOException;
import java.security.SecureRandom;

final class ZipCryptoEncryption implements EntryEncryption {
    private static final int VERSION_NEEDED = ZipRecords.VERSION_ZIP64;
    private static final int HEADER_BYTES = 12;
    private static final int CHECK_BYTE_SHIFT = 8;

    private static final int INITIAL_KEY_ZERO = 305419896;
    private static final int INITIAL_KEY_ONE = 591751049;
    private static final int INITIAL_KEY_TWO = 878082192;
    private static final int KEY_ONE_MULTIPLIER = 134775813;
    private static final int CRC_POLYNOMIAL = 0xEDB88320;
    private static final int[] CRC_TABLE = crcTable();
    private static final byte[] NO_EXTRA_FIELD = new byte[0];
    private static final int MAXIMUM_ASCII = 0x7F;

    private final byte[] header = new byte[HEADER_BYTES];
    private int keyZero = INITIAL_KEY_ZERO;
    private int keyOne = INITIAL_KEY_ONE;
    private int keyTwo = INITIAL_KEY_TWO;

    ZipCryptoEncryption(char[] password, SecureRandom random, int dosTime) {
        for (char character : password) {
            updateKeys(character);
        }
        random.nextBytes(header);
        // The CRC is unknown while streaming, so the check byte is the high byte of the DOS time (bit 3 convention).
        header[HEADER_BYTES - 1] = (byte) (dosTime >>> CHECK_BYTE_SHIFT);
        encrypt(header, 0, HEADER_BYTES);
    }

    static boolean isAscii(char[] password) {
        for (char character : password) {
            if (character > MAXIMUM_ASCII) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int versionNeeded() {
        return VERSION_NEEDED;
    }

    @Override
    public int method() {
        return ZipRecords.METHOD_DEFLATED;
    }

    @Override
    public byte[] extraField() {
        return NO_EXTRA_FIELD;
    }

    @Override
    public boolean storesCrc() {
        return true;
    }

    @Override
    public void writePrefix(ZipRecords sink) throws IOException {
        sink.write(header, 0, HEADER_BYTES);
    }

    @Override
    public void encrypt(byte[] data, int offset, int length) {
        for (int index = offset; index < offset + length; index++) {
            int plain = data[index] & 0xFF;
            int stream = keyTwo | 2;
            data[index] = (byte) (plain ^ ((stream * (stream ^ 1)) >>> 8));
            updateKeys(plain);
        }
    }

    @Override
    public void writeSuffix(ZipRecords sink) {}

    @Override
    public void close() {
        keyZero = 0;
        keyOne = 0;
        keyTwo = 0;
    }

    private void updateKeys(int plain) {
        keyZero = crcStep(keyZero, plain);
        keyOne = (keyOne + (keyZero & 0xFF)) * KEY_ONE_MULTIPLIER + 1;
        keyTwo = crcStep(keyTwo, keyOne >>> 24);
    }

    private static int crcStep(int crc, int value) {
        return (crc >>> 8) ^ CRC_TABLE[(crc ^ value) & 0xFF];
    }

    private static int[] crcTable() {
        int[] table = new int[256];
        for (int entry = 0; entry < table.length; entry++) {
            int crc = entry;
            for (int bit = 0; bit < Byte.SIZE; bit++) {
                crc = (crc & 1) != 0 ? (crc >>> 1) ^ CRC_POLYNOMIAL : crc >>> 1;
            }
            table[entry] = crc;
        }
        return table;
    }
}
