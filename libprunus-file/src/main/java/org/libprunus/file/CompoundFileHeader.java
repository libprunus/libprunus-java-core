package org.libprunus.file;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

record CompoundFileHeader(
        int version,
        int sectorSize,
        int sectorCount,
        int directoryCount,
        int fatCount,
        int directoryStart,
        int miniFatStart,
        int miniFatCount,
        int difatStart,
        int difatCount,
        int[] initialFatSectors) {
    static final int FREE = -1;
    static final int END = -2;
    static final int FAT = -3;
    static final int DIFAT = -4;
    private static final byte[] SIGNATURE = {
        (byte) 0xd0, (byte) 0xcf, 0x11, (byte) 0xe0, (byte) 0xa1, (byte) 0xb1, 0x1a, (byte) 0xe1
    };

    static CompoundFileHeader read(FileInspectionInput input) throws IOException {
        byte[] bytes = new byte[512];
        input.readFully(0, bytes, 0, bytes.length);
        require(Arrays.equals(SIGNATURE, Arrays.copyOf(bytes, 8)));
        ByteBuffer header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int index = 8; index < 24; index++) require(bytes[index] == 0);
        int version = Short.toUnsignedInt(header.getShort(26));
        require(version == 3 || version == 4);
        int sectorSize = version == 3 ? 512 : 4096;
        require(Short.toUnsignedInt(header.getShort(28)) == 0xfffe);
        require(header.getShort(30) == (version == 3 ? 9 : 12));
        require(header.getShort(32) == 6);
        for (int index = 34; index < 40; index++) require(bytes[index] == 0);
        require(input.size() >= sectorSize * 2L && input.size() % sectorSize == 0);
        long count = input.size() / sectorSize - 1;
        require(count <= Integer.MAX_VALUE);
        int sectors = (int) count;
        int directoryCount = header.getInt(40);
        int fatCount = header.getInt(44);
        int directoryStart = header.getInt(48);
        int miniFatStart = header.getInt(60);
        int miniFatCount = header.getInt(64);
        int difatStart = header.getInt(68);
        int difatCount = header.getInt(72);
        require(directoryCount >= 0 && directoryCount <= sectors);
        require(version != 3 || directoryCount == 0);
        require(version != 4 || directoryCount > 0);
        require(fatCount > 0 && fatCount <= sectors);
        require(fatCount * (long) (sectorSize / 4) >= sectors);
        require(directoryStart >= 0 && directoryStart < sectors);
        require(header.getInt(56) == 4096);
        require(miniFatCount >= 0 && miniFatCount <= sectors);
        require(difatCount >= 0 && difatCount <= sectors);
        require(validStart(miniFatStart, miniFatCount, sectors));
        require(validStart(difatStart, difatCount, sectors));
        int[] initial = new int[109];
        for (int index = 0; index < initial.length; index++) initial[index] = header.getInt(76 + index * 4);
        if (version == 4) {
            byte[] padding = new byte[3584];
            input.readFully(512, padding, 0, padding.length);
            for (byte value : padding) require(value == 0);
        }
        return new CompoundFileHeader(
                version,
                sectorSize,
                sectors,
                directoryCount,
                fatCount,
                directoryStart,
                miniFatStart,
                miniFatCount,
                difatStart,
                difatCount,
                initial);
    }

    private static boolean validStart(int start, int count, int sectors) {
        return count == 0 ? start == END : start >= 0 && start < sectors;
    }

    static void require(boolean condition) throws EOFException {
        if (!condition) throw new EOFException("Invalid compound file structure");
    }
}
