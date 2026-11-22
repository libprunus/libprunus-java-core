package org.libprunus.crypto.zip.fixture

class RawEntry {
    String name
    int localVersionNeeded
    int localFlags
    int localMethod
    int localTime
    long localCrc
    long localCompressedSize
    long localUncompressedSize
    Map<Integer, byte[]> extras
    int dataStart
    int dataLength
    int descriptorSignature
    long descriptorCrc
    long descriptorCompressedSize
    long descriptorUncompressedSize
}
