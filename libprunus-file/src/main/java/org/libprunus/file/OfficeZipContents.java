package org.libprunus.file;

import static org.libprunus.file.OfficePackageAbort.INCONSISTENT_ENTRY;
import static org.libprunus.file.OfficePackageAbort.require;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.util.zip.CRC32;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;

final class OfficeZipContents {
    private final ZipFile zip;
    private final FileInspectionBudget budget;
    private final Runnable checkpoint;
    private final long startingAllowance;
    private final byte[] discard = new byte[4096];
    private final byte[] single = new byte[1];
    private final CRC32 checksum = new CRC32();

    OfficeZipContents(ZipFile zip, FileInspectionBudget budget, Runnable checkpoint) {
        this.zip = zip;
        this.budget = budget;
        this.checkpoint = checkpoint;
        this.startingAllowance = budget.remainingExpandedBytes();
    }

    long expandedBytes() {
        return startingAllowance - budget.remainingExpandedBytes();
    }

    void drain(OfficeZipMember member) {
        read(member, input -> {});
    }

    void read(OfficeZipMember member, Reader reader) {
        checkpoint.run();
        checksum.reset();
        try (MemberInput input = new MemberInput(member)) {
            reader.read(input);
            OfficePackageStreams.drain(input, discard);
        } catch (IOException malformed) {
            throw OfficePackageAbort.refused(INCONSISTENT_ENTRY);
        }
    }

    private InputStream open(OfficeZipMember member) throws IOException {
        ZipArchiveEntry entry = member.entry();
        return switch (member.compression()) {
            case STORED -> zip.getInputStream(entry);
            case DEFLATED -> new Deflated(zip.getRawInputStream(entry));
        };
    }

    @FunctionalInterface
    interface Reader {
        void read(InputStream input);
    }

    private final class MemberInput extends InputStream {
        private final ZipArchiveEntry entry;
        private final InputStream content;
        private final InputStream expanded;
        private long size;

        MemberInput(OfficeZipMember member) throws IOException {
            entry = member.entry();
            content = open(member);
            expanded = budget.expandedStream(content);
        }

        @Override
        public int read() {
            return read(single, 0, 1) < 0 ? -1 : Byte.toUnsignedInt(single[0]);
        }

        @Override
        public int read(byte[] bytes, int offset, int length) {
            checkpoint.run();
            int count;
            try {
                count = expanded.read(bytes, offset, length);
            } catch (IOException malformed) {
                throw OfficePackageAbort.refused(INCONSISTENT_ENTRY);
            }
            if (count < 0) {
                require(size == entry.getSize() && checksum.getValue() == entry.getCrc(), INCONSISTENT_ENTRY);
                if (content instanceof Deflated deflated) deflated.verify(entry.getCompressedSize());
            } else if (count > 0) {
                size += count;
                checksum.update(bytes, offset, count);
            }
            return count;
        }

        @Override
        public void close() throws IOException {
            content.close();
        }
    }

    private static final class Deflated extends InflaterInputStream {
        private static final byte[] PADDING = {0};

        Deflated(InputStream raw) {
            super(new SequenceInputStream(raw, new ByteArrayInputStream(PADDING)), new Inflater(true));
        }

        void verify(long compressedSize) {
            require(inf.finished() && inf.getBytesRead() == compressedSize, INCONSISTENT_ENTRY);
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                inf.end();
            }
        }
    }
}
