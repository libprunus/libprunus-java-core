package org.libprunus.file;

import static org.libprunus.file.OfficePackageAbort.INCONSISTENT_ENTRY;
import static org.libprunus.file.OfficePackageAbort.require;

import java.util.zip.ZipEntry;
import org.apache.commons.compress.archivers.zip.GeneralPurposeBit;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;

final class OfficeZipMember {
    private static final int DEFLATE_OPTION_FLAGS = 0x0006;
    private final ZipArchiveEntry entry;
    private final Compression compression;

    private OfficeZipMember(ZipArchiveEntry entry, Compression compression) {
        this.entry = entry;
        this.compression = compression;
    }

    static OfficeZipMember supported(ZipArchiveEntry entry, GeneralPurposeBit supportedFlags, byte[] encodedFlags) {
        Compression compression = switch (entry.getMethod()) {
            case ZipEntry.STORED -> Compression.STORED;
            case ZipEntry.DEFLATED -> Compression.DEFLATED;
            default -> throw OfficePackageAbort.refused(INCONSISTENT_ENTRY);
        };
        GeneralPurposeBit flags = entry.getGeneralPurposeBit();
        supportedFlags.useUTF8ForNames(flags.usesUTF8ForNames());
        supportedFlags.useDataDescriptor(compression == Compression.DEFLATED && flags.usesDataDescriptor());
        supportedFlags.encode(encodedFlags, 0);
        int allowed = LittleEndian.unsignedShort(encodedFlags, 0) | compression.additionalFlags;
        require((entry.getRawFlag() & ~allowed) == 0, INCONSISTENT_ENTRY);
        return new OfficeZipMember(entry, compression);
    }

    ZipArchiveEntry entry() {
        return entry;
    }

    Compression compression() {
        return compression;
    }

    enum Compression {
        STORED(0),
        DEFLATED(DEFLATE_OPTION_FLAGS);

        private final int additionalFlags;

        Compression(int additionalFlags) {
            this.additionalFlags = additionalFlags;
        }
    }
}
