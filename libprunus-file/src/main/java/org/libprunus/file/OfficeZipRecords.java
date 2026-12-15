package org.libprunus.file;

final class OfficeZipRecords {
    static final int LOCAL_SIGNATURE = 0x04034b50;
    static final int CENTRAL_SIGNATURE = 0x02014b50;
    static final int END_SIGNATURE = 0x06054b50;
    static final int DESCRIPTOR_SIGNATURE = 0x08074b50;
    static final int ZIP64_LOCATOR_SIGNATURE = 0x07064b50;
    static final int ZIP64_END_SIGNATURE = 0x06064b50;
    static final long ZIP64_INT_SENTINEL = 0xffffffffL;
    static final int ZIP64_SHORT_SENTINEL = 0xffff;
    static final int LOCAL_RECORD_BYTES = 30;
    static final int END_RECORD_BYTES = 22;

    private OfficeZipRecords() {}
}
