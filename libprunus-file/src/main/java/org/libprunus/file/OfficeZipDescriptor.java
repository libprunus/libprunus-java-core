package org.libprunus.file;

import org.jspecify.annotations.Nullable;

enum OfficeZipDescriptor {
    NARROW(Integer.BYTES, Signature.ABSENT),
    SIGNED_NARROW(Integer.BYTES, Signature.PRESENT),
    ZIP64(Long.BYTES, Signature.ABSENT),
    SIGNED_ZIP64(Long.BYTES, Signature.PRESENT);

    private static final OfficeZipDescriptor[] DESCRIPTORS = values();
    private final int sizeWidth;
    private final Signature signature;

    OfficeZipDescriptor(int sizeWidth, Signature signature) {
        this.sizeWidth = sizeWidth;
        this.signature = signature;
    }

    static @Nullable OfficeZipDescriptor forLength(long length) {
        for (OfficeZipDescriptor descriptor : DESCRIPTORS) {
            if (descriptor.length() == length) return descriptor;
        }
        return null;
    }

    int length() {
        return checksumOffset() + Integer.BYTES + 2 * sizeWidth;
    }

    int checksumOffset() {
        return signed() ? Integer.BYTES : 0;
    }

    int sizeWidth() {
        return sizeWidth;
    }

    boolean signed() {
        return signature == Signature.PRESENT;
    }

    boolean zip64() {
        return sizeWidth == Long.BYTES;
    }

    private enum Signature {
        ABSENT,
        PRESENT
    }
}
