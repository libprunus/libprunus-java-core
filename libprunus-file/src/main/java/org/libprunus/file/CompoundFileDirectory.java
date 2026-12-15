package org.libprunus.file;

import static org.libprunus.file.CompoundFileHeader.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

final class CompoundFileDirectory {
    record Contents(boolean encrypted, long bytes, int nestedDepth, long largestStreamBytes) {}

    static Contents inspect(CompoundFileSectors sectors, CompoundFileHeader header, FileInspectionBudget budget)
            throws IOException {
        List<Entry> entries = read(sectors, header, budget);
        Entry root = entries.getFirst();
        require(root.kind() == Kind.ROOT
                && root.left() == FREE
                && root.right() == FREE
                && root.name().equals("Root Entry"));
        sectors.prepareMiniStream(root.start(), root.size());
        Map<Integer, Integer> visited = new HashMap<>();
        ArrayDeque<Visit> stack = new ArrayDeque<>();
        push(stack, Visit.rootChild(root), entries, budget);
        int markers = 0;
        int nestedDepth = 0;
        long bytes = 0;
        long largestStreamBytes = root.size();
        while (!stack.isEmpty()) {
            sectors.checkDirectoryVisit();
            budget.consumeWork();
            Visit visit = stack.pop();
            Integer previous = visited.putIfAbsent(visit.index(), visit.previous());
            if (previous != null) {
                int ancestor = visit.previous();
                while (ancestor != 0) {
                    sectors.checkDirectoryVisit();
                    budget.consumeWork();
                    if (ancestor == visit.index()) throw FileInspectionBudget.complexityExceeded();
                    Integer predecessor = visited.get(ancestor);
                    if (predecessor == null) throw new InvalidStructure();
                    ancestor = predecessor;
                }
                throw new InvalidStructure();
            }
            Entry entry = entries.get(visit.index());
            require(entry.kind() != Kind.UNUSED && entry.kind() != Kind.ROOT);
            require(visit.previousColor() != 0 || entry.color() != 0);
            require(visit.lower() == null || compare(entry.name(), visit.lower()) > 0);
            require(visit.upper() == null || compare(entry.name(), visit.upper()) < 0);
            if (entry.right() != FREE) push(stack, visit.rightOf(entry), entries, budget);
            if (entry.left() != FREE) push(stack, visit.leftOf(entry), entries, budget);
            switch (entry.kind()) {
                case STREAM -> {
                    require(entry.child() == FREE);
                    sectors.stream(entry.start(), entry.size());
                    if (entry.size() > Long.MAX_VALUE - bytes) throw FileInspectionBudget.expansionExceeded();
                    bytes += entry.size();
                    largestStreamBytes = Math.max(largestStreamBytes, entry.size());
                    if (visit.parent() == 0 && compare(entry.name(), "EncryptedPackage") == 0) markers++;
                }
                case STORAGE -> {
                    require(entry.start() == 0 && entry.size() == 0);
                    nestedDepth = Math.max(nestedDepth, visit.depth() + 1);
                    if (entry.child() != FREE) push(stack, visit.childOf(entry), entries, budget);
                }
                case UNUSED, ROOT -> throw new InvalidStructure();
            }
        }
        for (int index = 1; index < entries.size(); index++) {
            sectors.checkDirectoryVisit();
            budget.consumeWork();
            require(entries.get(index).kind() == Kind.UNUSED || visited.containsKey(index));
        }
        return new Contents(markers == 1, bytes, nestedDepth, largestStreamBytes);
    }

    private static List<Entry> read(CompoundFileSectors sectors, CompoundFileHeader header, FileInspectionBudget budget)
            throws IOException {
        List<Entry> entries = new ArrayList<>();
        byte[] page = new byte[header.sectorSize()];
        int sector = header.directoryStart();
        int sectorCount = 0;
        while (sector != END) {
            sectors.claimDirectory(sector);
            sectors.readPage(sector, page);
            for (int offset = 0; offset < page.length; offset += 128) {
                sectors.checkDirectoryVisit();
                budget.consumeMember();
                budget.consumeWork();
                entries.add(Entry.read(page, offset, header));
            }
            sectorCount++;
            sector = sectors.next(sector);
        }
        require(!entries.isEmpty() && (header.version() != 4 || sectorCount == header.directoryCount()));
        for (Entry entry : entries) {
            sectors.checkDirectoryVisit();
            if (entry.kind() != Kind.UNUSED) {
                require(pointer(entry.left(), entries.size())
                        && pointer(entry.right(), entries.size())
                        && pointer(entry.child(), entries.size()));
            }
        }
        return entries;
    }

    private static boolean pointer(int index, int size) {
        return index == FREE || index > 0 && index < size;
    }

    private static void push(ArrayDeque<Visit> stack, Visit visit, List<Entry> entries, FileInspectionBudget budget)
            throws IOException {
        if (visit.index() == FREE) return;
        budget.consumeWork();
        require(visit.index() > 0 && visit.index() < entries.size());
        if (stack.size() >= entries.size()) throw FileInspectionBudget.complexityExceeded();
        stack.push(visit);
    }

    static int compare(String left, String right) {
        int length = Integer.compare(left.length(), right.length());
        if (length != 0) return length;
        for (int index = 0; index < left.length(); index++) {
            int compared = Character.compare(
                    Character.toUpperCase(left.charAt(index)), Character.toUpperCase(right.charAt(index)));
            if (compared != 0) return compared;
        }
        return 0;
    }

    private record Entry(Kind kind, String name, int color, int left, int right, int child, int start, long size) {
        private static Entry unused() {
            return new Entry(Kind.UNUSED, "", 1, FREE, FREE, FREE, END, 0);
        }

        static Entry read(byte[] bytes, int offset, CompoundFileHeader header) throws IOException {
            ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            Kind kind = Kind.read(Byte.toUnsignedInt(bytes[offset + 66]));
            if (kind == Kind.UNUSED) return unused();
            int length = LittleEndian.unsignedShort(buffer, offset + 64);
            require(length >= 4 && length <= 64 && length % 2 == 0);
            require(buffer.getShort(offset + length - 2) == 0);
            String name;
            try {
                name = StandardCharsets.UTF_16LE
                        .newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes, offset, length - 2))
                        .toString();
            } catch (CharacterCodingException invalid) {
                throw new InvalidStructure();
            }
            for (int index = 0; index < name.length(); index++) {
                char character = name.charAt(index);
                require(character != 0
                        && character != '/'
                        && character != '\\'
                        && character != ':'
                        && character != '!');
            }
            int color = Byte.toUnsignedInt(bytes[offset + 67]);
            require(color == 0 || color == 1);
            long size = buffer.getLong(offset + 120);
            require(size >= 0 && (header.version() != 3 || size <= 0x80000000L));
            if (kind == Kind.STREAM) {
                for (int index = 80; index < 96; index++) require(bytes[offset + index] == 0);
                require(buffer.getLong(offset + 100) == 0 && buffer.getLong(offset + 108) == 0);
            }
            if (kind == Kind.ROOT) require(buffer.getLong(offset + 100) == 0);
            int left = buffer.getInt(offset + 68);
            int right = buffer.getInt(offset + 72);
            int child = buffer.getInt(offset + 76);
            int start = buffer.getInt(offset + 116);
            return new Entry(kind, name, color, left, right, child, start, size);
        }
    }

    private record Visit(
            int index,
            int parent,
            @Nullable String lower,
            @Nullable String upper,
            int previousColor,
            int previous,
            int depth) {
        static Visit rootChild(Entry root) {
            return storageChild(root, 0, 0);
        }

        Visit childOf(Entry storage) {
            return storageChild(storage, index, depth + 1);
        }

        private static Visit storageChild(Entry storage, int parent, int depth) {
            @Nullable String lower = null;
            @Nullable String upper = null;
            return new Visit(storage.child(), parent, lower, upper, 1, parent, depth);
        }

        Visit rightOf(Entry entry) {
            return new Visit(entry.right(), parent, entry.name(), upper, entry.color(), index, depth);
        }

        Visit leftOf(Entry entry) {
            return new Visit(entry.left(), parent, lower, entry.name(), entry.color(), index, depth);
        }
    }

    private enum Kind {
        UNUSED,
        STORAGE,
        STREAM,
        ROOT;

        static Kind read(int value) throws InvalidStructure {
            return switch (value) {
                case 0 -> UNUSED;
                case 1 -> STORAGE;
                case 2 -> STREAM;
                case 5 -> ROOT;
                default -> throw new InvalidStructure();
            };
        }
    }
}
