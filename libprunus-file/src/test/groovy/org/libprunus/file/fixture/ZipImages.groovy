package org.libprunus.file.fixture

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import java.util.zip.Deflater

final class ZipImages {
    static final int STORED = 0
    static final int DEFLATED = 8
    static final int DESCRIPTOR_FLAG = 8
    static final int UTF8_FLAG = 0x800

    enum Descriptor { NONE, NARROW, SIGNED_NARROW, ZIP64, SIGNED_ZIP64 }

    static final class Entry {
        String name
        byte[] content = new byte[0]
        int method = DEFLATED
        int extraFlags
        Descriptor descriptor = Descriptor.NONE
        byte[] rawName
        byte[] localExtra = new byte[0]
        byte[] centralExtra = new byte[0]
        byte[] trailing = new byte[0]
        boolean zip64Central
        boolean zip64Local
        long localOffset
        long dataOffset
        long descriptorOffset
        long centralOffset
        int compressedLength
        long crc
    }

    static final class Image {
        List<Entry> entries = []
        byte[] bytes
        long directoryStart
        long directoryEnd
        long endRecord
        long zip64Record = -1
    }

    static Entry entry(Map options = [:], String name, byte[] content) {
        def entry = new Entry(name: name, content: content)
        options.each { key, value -> entry."$key" = value }
        entry
    }

    static Image build(List<Entry> entries, boolean zip64End = false, String comment = '', byte[] prefix = new byte[0]) {
        def output = new ByteArrayOutputStream()
        output.write(prefix)
        def image = new Image(entries: entries)
        entries.each { entry ->
            def crc = new CRC32()
            crc.update(entry.content)
            entry.crc = crc.value
            byte[] data = entry.method == STORED ? entry.content : deflate(entry.content)
            entry.compressedLength = data.length
            byte[] nameBytes = entry.rawName ?: entry.name.getBytes(StandardCharsets.UTF_8)
            boolean described = entry.descriptor != Descriptor.NONE
            int flags = entry.extraFlags | (described ? DESCRIPTOR_FLAG : 0)
            entry.localOffset = output.size()
            byte[] localExtra = entry.localExtra
            if (entry.zip64Local) {
                localExtra = concat(localExtra, zip64Sizes(entry.content.length, data.length))
            }
            def header = littleEndianBuffer(30)
            header.putInt(0x04034b50).putShort((short) 20).putShort((short) flags).putShort((short) entry.method)
            header.putInt(0)
            header.putInt(described ? 0 : (int) entry.crc)
            header.putInt(entry.zip64Local ? -1 : (described ? 0 : data.length))
            header.putInt(entry.zip64Local ? -1 : (described ? 0 : entry.content.length))
            header.putShort((short) nameBytes.length).putShort((short) localExtra.length)
            output.write(header.array())
            output.write(nameBytes)
            output.write(localExtra)
            entry.dataOffset = output.size()
            output.write(data)
            entry.descriptorOffset = output.size()
            switch (entry.descriptor) {
                case Descriptor.NONE -> { }
                case Descriptor.NARROW -> output.write(descriptor(false, false, entry, data.length))
                case Descriptor.SIGNED_NARROW -> output.write(descriptor(true, false, entry, data.length))
                case Descriptor.ZIP64 -> output.write(descriptor(false, true, entry, data.length))
                case Descriptor.SIGNED_ZIP64 -> output.write(descriptor(true, true, entry, data.length))
            }
            output.write(entry.trailing)
        }
        image.directoryStart = output.size()
        entries.each { entry ->
            byte[] nameBytes = entry.rawName ?: entry.name.getBytes(StandardCharsets.UTF_8)
            boolean described = entry.descriptor != Descriptor.NONE
            int flags = entry.extraFlags | (described ? DESCRIPTOR_FLAG : 0)
            byte[] extra = entry.centralExtra
            if (entry.zip64Central) {
                extra = concat(extra, zip64SizesAndOffset(entry.content.length, entry.compressedLength, entry.localOffset))
            }
            entry.centralOffset = output.size()
            def header = littleEndianBuffer(46)
            header.putInt(0x02014b50).putShort((short) 20).putShort((short) 20).putShort((short) flags)
            header.putShort((short) entry.method).putInt(0).putInt((int) entry.crc)
            header.putInt(entry.zip64Central ? -1 : entry.compressedLength)
            header.putInt(entry.zip64Central ? -1 : entry.content.length)
            header.putShort((short) nameBytes.length).putShort((short) extra.length).putShort((short) 0)
            header.putShort((short) 0).putShort((short) 0).putInt(0)
            header.putInt(entry.zip64Central ? -1 : (int) entry.localOffset)
            output.write(header.array())
            output.write(nameBytes)
            output.write(extra)
        }
        image.directoryEnd = output.size()
        long size = image.directoryEnd - image.directoryStart
        if (zip64End) {
            image.zip64Record = output.size()
            def record = littleEndianBuffer(56)
            record.putInt(0x06064b50).putLong(44).putShort((short) 45).putShort((short) 45).putInt(0).putInt(0)
            record.putLong(entries.size()).putLong(entries.size()).putLong(size).putLong(image.directoryStart)
            output.write(record.array())
            def locator = littleEndianBuffer(20)
            locator.putInt(0x07064b50).putInt(0).putLong(image.zip64Record).putInt(1)
            output.write(locator.array())
        }
        image.endRecord = output.size()
        byte[] commentBytes = comment.getBytes(StandardCharsets.UTF_8)
        def end = littleEndianBuffer(22)
        end.putInt(0x06054b50).putShort((short) 0).putShort((short) 0)
        end.putShort((short) (zip64End ? -1 : entries.size())).putShort((short) (zip64End ? -1 : entries.size()))
        end.putInt(zip64End ? -1 : (int) size).putInt(zip64End ? -1 : (int) image.directoryStart)
        end.putShort((short) commentBytes.length)
        output.write(end.array())
        output.write(commentBytes)
        image.bytes = output.toByteArray()
        image
    }

    static byte[] deflate(byte[] content) {
        def deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(content)
        deflater.finish()
        def output = new ByteArrayOutputStream()
        byte[] buffer = new byte[4096]
        while (!deflater.finished()) output.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        output.toByteArray()
    }

    static byte[] extraField(int id, byte[] payload) {
        def buffer = littleEndianBuffer(4 + payload.length)
        buffer.putShort((short) id).putShort((short) payload.length).put(payload)
        buffer.array()
    }

    static byte[] unicodePath(byte[] rawName, String unicode, int version = 1, Long checksum = null) {
        def crc = new CRC32()
        crc.update(rawName)
        byte[] name = unicode.getBytes(StandardCharsets.UTF_8)
        def payload = littleEndianBuffer(5 + name.length)
        payload.put((byte) version).putInt((int) (checksum == null ? crc.value : checksum)).put(name)
        extraField(0x7075, payload.array())
    }

    static byte[] zip64Sizes(long size, long compressed) {
        def payload = littleEndianBuffer(16)
        payload.putLong(size).putLong(compressed)
        extraField(1, payload.array())
    }

    static byte[] zip64SizesAndOffset(long size, long compressed, long offset) {
        def payload = littleEndianBuffer(24)
        payload.putLong(size).putLong(compressed).putLong(offset)
        extraField(1, payload.array())
    }

    static byte[] patch(byte[] bytes, long offset, int width, long value) {
        byte[] copy = bytes.clone()
        BinaryPatches.patched(copy, (int) offset, width, value)
    }

    static byte[] concat(byte[]... parts) {
        def output = new ByteArrayOutputStream()
        parts.each { output.write(it) }
        output.toByteArray()
    }

    static ByteBuffer littleEndianBuffer(int length) {
        ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
    }

    private static byte[] descriptor(boolean signed, boolean zip64, Entry entry, int compressed) {
        def buffer = littleEndianBuffer((signed ? 4 : 0) + 4 + (zip64 ? 16 : 8))
        if (signed) buffer.putInt(0x08074b50)
        buffer.putInt((int) entry.crc)
        if (zip64) buffer.putLong(compressed).putLong(entry.content.length)
        else buffer.putInt(compressed).putInt(entry.content.length)
        buffer.array()
    }

    static List<Entry> packageEntries(Map<String, byte[]> parts, Map options = [:]) {
        parts.collect { name, content -> entry(options, name, content) }
    }
}
