package org.libprunus.file.fixture

import java.awt.image.BufferedImage
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import javax.imageio.ImageIO
import org.libprunus.file.FileInspectionResult

final class ImageFixtures {
    private static final int START_OF_SCAN = 0xda
    private static final int PNG_SIGNATURE_LENGTH = 8
    private static final int PNG_CHUNK_OVERHEAD = 12
    private static final int PNG_HEADER_DATA_LENGTH = 13

    enum PngShape {
        SPLIT_DATA(FileInspectionResult.MATCH),
        ANCILLARY_BEFORE_DATA(FileInspectionResult.MATCH),
        ANCILLARY_AFTER_DATA(FileInspectionResult.MATCH),
        SECOND_HEADER(FileInspectionResult.MISMATCH),
        FIRST_CHUNK_NOT_HEADER(FileInspectionResult.MISMATCH),
        DATA_BEFORE_HEADER(FileInspectionResult.MISMATCH),
        DATA_AFTER_ANCILLARY_AFTER_DATA(FileInspectionResult.MISMATCH),
        EMPTY_DATA(FileInspectionResult.MISMATCH),
        END_WITH_PAYLOAD(FileInspectionResult.MISMATCH),
        TRAILING_BYTES(FileInspectionResult.MISMATCH),
        CHUNK_HEADER_CUT_SHORT(FileInspectionResult.MISMATCH),
        CHUNK_EXTENT_ONE_PAST_END(FileInspectionResult.MISMATCH)

        final FileInspectionResult expected

        PngShape(FileInspectionResult expected) { this.expected = expected }
    }

    enum JpegShape {
        TEM_MARKER_BEFORE_SCAN(FileInspectionResult.MATCH),
        NUMBER_OF_LINES_BEFORE_SCAN(FileInspectionResult.MATCH),
        FILL_BYTE_AFTER_SEGMENT(FileInspectionResult.MATCH),
        FILL_BYTE_IN_SCAN(FileInspectionResult.MATCH),
        STUFFED_ZERO_IN_SCAN(FileInspectionResult.MATCH),
        RESTART_AND_TEM_MARKERS_IN_SCAN(FileInspectionResult.MATCH),
        COMMENT_AFTER_SCAN(FileInspectionResult.MATCH),
        NUMBER_OF_LINES_AFTER_SCAN(FileInspectionResult.MATCH),
        RESTART_MARKER_BEFORE_SCAN(FileInspectionResult.MISMATCH),
        ZERO_MARKER_BEFORE_SCAN(FileInspectionResult.MISMATCH),
        START_OF_IMAGE_AFTER_SCAN(FileInspectionResult.MISMATCH),
        ZERO_MARKER_AFTER_SEGMENT(FileInspectionResult.MISMATCH),
        RESTART_MARKER_AFTER_SEGMENT(FileInspectionResult.MISMATCH),
        SEGMENT_LENGTH_BELOW_TWO(FileInspectionResult.MISMATCH),
        SEGMENT_PAST_END(FileInspectionResult.MISMATCH),
        SEGMENT_NOT_FOLLOWED_BY_MARKER(FileInspectionResult.MISMATCH),
        EMPTY_SCAN(FileInspectionResult.MISMATCH),
        TRAILING_BYTES(FileInspectionResult.MISMATCH)

        final FileInspectionResult expected

        JpegShape(FileInspectionResult expected) { this.expected = expected }
    }

    static byte[] encoded(String format) {
        def output = new ByteArrayOutputStream()
        assert ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), format, output)
        output.toByteArray()
    }

    static byte[] png(PngShape shape) {
        def chunks = pngChunks(encoded('png'))
        def header = chunks.first()
        def data = chunks.findAll { it.type == 'IDAT' }
        def end = chunks.last()
        assert header.type == 'IHDR' && end.type == 'IEND' && data.size() >= 1
        byte[] whole = data.collect { it.data }.inject(new byte[0]) { joined, part -> concatenated(joined, part) } as byte[]
        byte[] half = whole[0..<(whole.length.intdiv(2))] as byte[]
        byte[] rest = whole[(whole.length.intdiv(2))..-1] as byte[]
        def note = chunk('tEXt', 'Sample note'.getBytes(StandardCharsets.UTF_8))
        switch (shape) {
            case PngShape.SPLIT_DATA:
                return pngOf([header, chunk('IDAT', half), chunk('IDAT', rest), end])
            case PngShape.ANCILLARY_BEFORE_DATA:
                return pngOf([header, note, chunk('IDAT', whole), end])
            case PngShape.ANCILLARY_AFTER_DATA:
                return pngOf([header, chunk('IDAT', whole), note, end])
            case PngShape.SECOND_HEADER:
                return pngOf([header, header, chunk('IDAT', whole), end])
            case PngShape.FIRST_CHUNK_NOT_HEADER:
                return pngOf([note, header, chunk('IDAT', whole), end])
            case PngShape.DATA_BEFORE_HEADER:
                return pngOf([chunk('IDAT', whole), header, end])
            case PngShape.DATA_AFTER_ANCILLARY_AFTER_DATA:
                return pngOf([header, chunk('IDAT', half), note, chunk('IDAT', rest), end])
            case PngShape.EMPTY_DATA:
                return pngOf([header, chunk('IDAT', new byte[0]), end])
            case PngShape.END_WITH_PAYLOAD:
                return pngOf([header, chunk('IDAT', whole), chunk('IEND', [1] as byte[])])
            case PngShape.TRAILING_BYTES:
                return concatenated(pngOf([header, chunk('IDAT', whole), end]), ([0, 0, 0] as byte[]))
            case PngShape.CHUNK_HEADER_CUT_SHORT:
                return concatenated(pngOf([header]), ([0, 0, 0, 0, 73] as byte[]))
            case PngShape.CHUNK_EXTENT_ONE_PAST_END:
                byte[] bytes = pngOf([header, chunk('IDAT', whole), end])
                int dataChunk = PNG_SIGNATURE_LENGTH + PNG_CHUNK_OVERHEAD + PNG_HEADER_DATA_LENGTH
                int remaining = bytes.length - dataChunk - PNG_CHUNK_OVERHEAD
                int onePastEnd = remaining + 1
                ByteBuffer.wrap(bytes).putInt(dataChunk, onePastEnd)
                return bytes
        }
    }

    static byte[] jpeg(JpegShape shape) {
        byte[] bytes = encoded('jpeg')
        int scan = (0..<(bytes.length - 1)).find { (bytes[it] & 255) == 255 && (bytes[it + 1] & 255) == START_OF_SCAN }
        int scanHeaderLength = ((bytes[scan + 2] & 255) << 8) | (bytes[scan + 3] & 255)
        int entropyStart = scan + 2 + scanHeaderLength
        assert entropyStart < bytes.length - 2
        byte[] beforeScan = bytes[2..<scan] as byte[]
        byte[] scanned = bytes[scan..<(bytes.length - 2)] as byte[]
        byte[] start = [255, 216] as byte[]
        byte[] end = [255, 217] as byte[]
        byte[] comment = [255, 254, 0, 2] as byte[]
        switch (shape) {
            case JpegShape.TEM_MARKER_BEFORE_SCAN:
                return concatenated(start, ([255, 1] as byte[]), beforeScan, scanned, end)
            case JpegShape.NUMBER_OF_LINES_BEFORE_SCAN:
                return concatenated(start, ([255, 220, 0, 4, 0, 3] as byte[]), beforeScan, scanned, end)
            case JpegShape.FILL_BYTE_AFTER_SEGMENT:
                return concatenated(start, beforeScan, scanned, comment, ([255] as byte[]), end)
            case JpegShape.FILL_BYTE_IN_SCAN:
                return concatenated(start, beforeScan, scanned, ([255] as byte[]), end)
            case JpegShape.STUFFED_ZERO_IN_SCAN:
                return concatenated(start, beforeScan, scanned, ([255, 0] as byte[]), end)
            case JpegShape.RESTART_AND_TEM_MARKERS_IN_SCAN:
                return concatenated(start, beforeScan, scanned, ([255, 208, 255, 1] as byte[]), end)
            case JpegShape.COMMENT_AFTER_SCAN:
                return concatenated(start, beforeScan, scanned, comment, end)
            case JpegShape.NUMBER_OF_LINES_AFTER_SCAN:
                return concatenated(start, beforeScan, scanned, ([255, 220, 0, 4, 0, 3, 85] as byte[]), end)
            case JpegShape.RESTART_MARKER_BEFORE_SCAN:
                return concatenated(start, ([255, 208] as byte[]), beforeScan, scanned, end)
            case JpegShape.ZERO_MARKER_BEFORE_SCAN:
                return concatenated(start, ([255, 0] as byte[]), beforeScan, scanned, end)
            case JpegShape.START_OF_IMAGE_AFTER_SCAN:
                return concatenated(start, beforeScan, scanned, start, end)
            case JpegShape.ZERO_MARKER_AFTER_SEGMENT:
                return concatenated(start, beforeScan, scanned, comment, ([255, 0] as byte[]), end)
            case JpegShape.RESTART_MARKER_AFTER_SEGMENT:
                return concatenated(start, beforeScan, scanned, comment, ([255, 208] as byte[]), end)
            case JpegShape.SEGMENT_LENGTH_BELOW_TWO:
                return concatenated(start, beforeScan, scanned, ([255, 254, 0, 1] as byte[]), end)
            case JpegShape.SEGMENT_PAST_END:
                return concatenated(start, beforeScan, scanned, ([255, 254, 0, 255] as byte[]), end)
            case JpegShape.SEGMENT_NOT_FOLLOWED_BY_MARKER:
                return concatenated(start, beforeScan, scanned, comment, ([65] as byte[]), end)
            case JpegShape.EMPTY_SCAN:
                return concatenated(start, beforeScan, (bytes[scan..<entropyStart] as byte[]), end)
            case JpegShape.TRAILING_BYTES:
                return concatenated(start, beforeScan, scanned, end, ([0, 0, 0] as byte[]))
        }
    }

    private static byte[] concatenated(byte[]... parts) {
        def output = new ByteArrayOutputStream()
        parts.each { output.write(it) }
        output.toByteArray()
    }

    private static List<Map> pngChunks(byte[] bytes) {
        def buffer = ByteBuffer.wrap(bytes)
        buffer.position(8)
        def chunks = []
        while (buffer.hasRemaining()) {
            int length = buffer.getInt()
            byte[] type = new byte[4]
            buffer.get(type)
            byte[] data = new byte[length]
            buffer.get(data)
            buffer.getInt()
            chunks << [type: new String(type, StandardCharsets.US_ASCII), data: data]
        }
        chunks
    }

    private static Map chunk(String type, byte[] data) {
        [type: type, data: data]
    }

    private static byte[] pngOf(List<Map> chunks) {
        def output = new ByteArrayOutputStream()
        output.write([137, 80, 78, 71, 13, 10, 26, 10] as byte[])
        chunks.each { chunk ->
            byte[] type = chunk.type.getBytes(StandardCharsets.US_ASCII)
            byte[] data = chunk.data
            def checksum = new CRC32()
            checksum.update(type)
            checksum.update(data)
            output.write(ByteBuffer.allocate(4).putInt(data.length).array())
            output.write(type)
            output.write(data)
            output.write(ByteBuffer.allocate(4).putInt((int) checksum.value).array())
        }
        output.toByteArray()
    }
}
