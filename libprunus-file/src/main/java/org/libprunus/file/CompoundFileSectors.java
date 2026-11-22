package org.libprunus.file;

import static org.libprunus.file.CompoundFileHeader.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

final class CompoundFileSectors {
    private static final int ALLOCATION_OWNER = 0;
    private static final int DIFAT_OWNER = -1;
    private static final int DIRECTORY_OWNER = -2;
    private static final int LOOKUP_PAGE_SIZE = 64;
    private final FileInspectionInput input;
    private final FileInspectionBudget budget;
    private final CompoundFileHeader header;
    private final List<Integer> fatSectors = new ArrayList<>();
    private final Map<Integer, Integer> claimed = new HashMap<>();
    private final Map<Integer, Integer> miniClaimed = new HashMap<>();
    private final byte[] fatPage = new byte[LOOKUP_PAGE_SIZE];
    private final byte[] miniPage = new byte[LOOKUP_PAGE_SIZE];
    private long cachedFat = -1;
    private long cachedMiniFat = -1;
    private int nextChainOwner = 1;
    private List<Integer> miniFat = List.of();
    private long miniStreamSize;

    CompoundFileSectors(FileInspectionInput input, FileInspectionBudget budget, CompoundFileHeader header)
            throws IOException {
        this.input = input;
        this.budget = budget;
        this.header = header;
        loadAllocation();
    }

    private void loadAllocation() throws IOException {
        for (int sector : header.initialFatSectors()) addFat(sector);
        int next = header.difatStart();
        List<Integer> extensions = new ArrayList<>();
        byte[] page = new byte[header.sectorSize()];
        int extensionCount = 0;
        while (next != END) {
            claim(next, DIFAT_OWNER);
            extensions.add(next);
            readPage(next, page);
            for (int offset = 0; offset < page.length - 4; offset += 4) addFat(littleEndianInt(page, offset));
            next = littleEndianInt(page, page.length - 4);
            extensionCount++;
        }
        require(extensionCount == header.difatCount() && fatSectors.size() == header.fatCount());
        for (int sector : fatSectors) require(next(sector) == FAT);
        for (int sector : extensions) require(next(sector) == DIFAT);
        for (int table = 0; table < fatSectors.size(); table++) {
            readPage(fatSectors.get(table), page);
            for (int offset = 0; offset < page.length; offset += 4) {
                budget.consumeWork();
                long sector = table * (long) (page.length / 4) + offset / 4;
                int value = littleEndianInt(page, offset);
                require(sector < header.sectorCount() ? validLink(value) : value == FREE);
                require(value != FAT && value != DIFAT || claimed.containsKey((int) sector));
            }
        }
    }

    private void addFat(int sector) throws IOException {
        budget.consumeWork();
        if (sector == FREE) {
            require(fatSectors.size() >= header.fatCount());
            return;
        }
        require(fatSectors.size() < header.fatCount());
        claim(sector, ALLOCATION_OWNER);
        fatSectors.add(sector);
    }

    private boolean validLink(int value) {
        return value >= 0 && value < header.sectorCount()
                || value == FREE
                || value == END
                || value == FAT
                || value == DIFAT;
    }

    private void claim(int sector, int owner) throws IOException {
        budget.consumeWork();
        require(sector >= 0 && sector < header.sectorCount());
        Integer previous = claimed.putIfAbsent(sector, owner);
        if (previous != null && owner != ALLOCATION_OWNER && previous == owner) throw FileInspectionBudget.exceeded();
        require(previous == null);
    }

    void claimDirectory(int sector) throws IOException {
        claim(sector, DIRECTORY_OWNER);
    }

    private int chainOwner() {
        if (nextChainOwner == Integer.MAX_VALUE) throw FileInspectionBudget.exceeded();
        return nextChainOwner++;
    }

    private void chain(int start, long expected, @Nullable List<Integer> destination) throws IOException {
        int owner = chainOwner();
        long count = 0;
        int sector = start;
        while (sector != END) {
            claim(sector, owner);
            count++;
            if (destination != null) destination.add(sector);
            sector = next(sector);
        }
        require(count == expected);
    }

    int next(int sector) throws IOException {
        budget.consumeWork();
        require(sector >= 0 && sector < header.sectorCount());
        int table = sector / (header.sectorSize() / 4);
        require(table < fatSectors.size());
        int slot = sector % (header.sectorSize() / 4);
        cachedFat = lookupPage(fatSectors.get(table), slot, fatPage, cachedFat);
        return littleEndianInt(fatPage, slot * 4 % fatPage.length);
    }

    private long lookupPage(int sector, int slot, byte[] page, long cached) throws IOException {
        require(sector >= 0 && sector < header.sectorCount());
        long offset = (sector + 1L) * header.sectorSize() + slot * 4L / page.length * page.length;
        if (cached != offset) input.readFully(offset, page, 0, page.length);
        return offset;
    }

    void readPage(int sector, byte[] page) throws IOException {
        budget.consumeWork();
        require(sector >= 0 && sector < header.sectorCount());
        require(page.length == header.sectorSize());
        input.readFully((sector + 1L) * header.sectorSize(), page, 0, page.length);
    }

    void prepareMiniStream(int start, long size) throws IOException {
        require(size >= 0 && size <= header.sectorCount() * (long) header.sectorSize());
        miniStreamSize = size;
        chain(start, sectorsFor(size, header.sectorSize()), null);
        miniFat = new ArrayList<>();
        chain(header.miniFatStart(), header.miniFatCount(), miniFat);
        require(size % 64 == 0);
        byte[] page = new byte[header.sectorSize()];
        for (int table = 0; table < miniFat.size(); table++) {
            readPage(miniFat.get(table), page);
            for (int offset = 0; offset < page.length; offset += 4) {
                budget.consumeWork();
                long sector = table * (long) (page.length / 4) + offset / 4;
                int next = littleEndianInt(page, offset);
                require(
                        sector < size / 64
                                ? next == END || next == FREE || next >= 0 && next < size / 64
                                : next == FREE);
            }
        }
    }

    void stream(int start, long size) throws IOException {
        require(size >= 0 && size <= header.sectorCount() * (long) header.sectorSize());
        if (size >= 4096) {
            chain(start, sectorsFor(size, header.sectorSize()), null);
            return;
        }
        int owner = chainOwner();
        long expected = sectorsFor(size, 64);
        long count = 0;
        int sector = start;
        while (sector != END) {
            budget.consumeWork();
            require(sector >= 0 && (sector + 1L) * 64 <= miniStreamSize);
            Integer previous = miniClaimed.putIfAbsent(sector, owner);
            if (previous != null && previous == owner) throw FileInspectionBudget.exceeded();
            require(previous == null);
            count++;
            int table = sector / (header.sectorSize() / 4);
            require(table < miniFat.size());
            int slot = sector % (header.sectorSize() / 4);
            cachedMiniFat = lookupPage(miniFat.get(table), slot, miniPage, cachedMiniFat);
            sector = littleEndianInt(miniPage, slot * 4 % miniPage.length);
        }
        require(count == expected);
    }

    static long sectorsFor(long size, int sectorSize) {
        return size / sectorSize + (size % sectorSize == 0 ? 0 : 1);
    }

    static int littleEndianInt(byte[] bytes, int offset) {
        return Byte.toUnsignedInt(bytes[offset])
                | Byte.toUnsignedInt(bytes[offset + 1]) << 8
                | Byte.toUnsignedInt(bytes[offset + 2]) << 16
                | Byte.toUnsignedInt(bytes[offset + 3]) << 24;
    }
}
