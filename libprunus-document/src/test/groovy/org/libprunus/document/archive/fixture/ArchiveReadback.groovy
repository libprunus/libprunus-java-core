package org.libprunus.document.archive.fixture

import static net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD
import static net.lingala.zip4j.model.enums.AesKeyStrength.KEY_STRENGTH_256
import static net.lingala.zip4j.model.enums.AesVersion.TWO
import static net.lingala.zip4j.model.enums.CompressionMethod.AES_INTERNAL_ONLY
import static net.lingala.zip4j.model.enums.CompressionMethod.DEFLATE
import static net.lingala.zip4j.model.enums.EncryptionMethod.AES
import static net.lingala.zip4j.model.enums.EncryptionMethod.NONE
import static net.lingala.zip4j.model.enums.EncryptionMethod.ZIP_STANDARD

import java.nio.file.Files
import java.nio.file.Path
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader
import org.libprunus.document.archive.ZipEncryption

final class ArchiveReadback {
    private static final int END_RECORD_BYTES = 22
    private static final int DIRECTORY_START_FIELD_OFFSET = 16
    private static final List<Integer> END_SIGNATURE = [80, 75, 5, 6]
    private static final List<Integer> DIRECTORY_SIGNATURE = [80, 75, 1, 2]

    static List<FileHeader> verifyArchive(Map<String, ?> options) {
        Path file = options.file
        byte[] archive = options.archive
        char[] passwordChars = options.passwordChars
        ZipEncryption mode = options.mode
        List<String> names = options.names
        List<byte[]> contents = options.contents
        Files.write(file, archive)
        new ZipFile(file.toFile(), passwordChars).withCloseable { zip ->
            assert zip.validZipFile
            def headers = zip.fileHeaders
            assert headers*.fileName == names
            assert headers*.uncompressedSize == contents.collect { (long) it.length }
            headers.eachWithIndex { FileHeader header, int index ->
                assert header.encrypted == (mode != null)
                if (mode == ZipEncryption.AES_256) {
                    assert header.encryptionMethod == AES
                    assert header.compressionMethod == AES_INTERNAL_ONLY
                    assert header.aesExtraDataRecord.aesVersion == TWO
                    assert header.aesExtraDataRecord.aesKeyStrength == KEY_STRENGTH_256
                    assert header.aesExtraDataRecord.compressionMethod == DEFLATE
                } else {
                    assert header.encryptionMethod == (mode == null ? NONE : ZIP_STANDARD)
                    assert header.compressionMethod == DEFLATE
                }
                byte[] actual = zip.getInputStream(header).withCloseable { it.readAllBytes() }
                int firstMismatch = Arrays.mismatch(actual, contents[index])
                assert firstMismatch == -1
            }
            headers
        }
    }

    static boolean rejectsPassword(Path file, char[] password) {
        try {
            new ZipFile(file.toFile(), password).withCloseable { zip ->
                zip.fileHeaders.each { header -> zip.getInputStream(header).withCloseable { it.readAllBytes() } }
            }
            false
        } catch (ZipException rejected) {
            if (rejected.type != WRONG_PASSWORD) {
                throw rejected
            }
            true
        }
    }

    static boolean hasCentralDirectory(Path file, byte[] bytes) {
        if (bytes.length == 0) {
            return false
        }
        Files.write(file, bytes)
        new ZipFile(file.toFile()).withCloseable { it.validZipFile }
    }

    static int directoryOffset(byte[] archive) {
        int end = archive.length - END_RECORD_BYTES
        assert archive[end..<(end + END_SIGNATURE.size())] == END_SIGNATURE
        int offset = 0
        for (int index = 0; index < Integer.BYTES; index++) {
            offset |= Byte.toUnsignedInt(archive[end + DIRECTORY_START_FIELD_OFFSET + index]) << (Byte.SIZE * index)
        }
        assert archive[offset..<(offset + DIRECTORY_SIGNATURE.size())] == DIRECTORY_SIGNATURE
        offset
    }
}
