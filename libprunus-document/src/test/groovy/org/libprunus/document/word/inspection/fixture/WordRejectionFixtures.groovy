package org.libprunus.document.word.inspection.fixture

import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.apache.poi.poifs.crypt.EncryptionInfo
import org.apache.poi.poifs.crypt.EncryptionMode
import org.apache.poi.poifs.crypt.Encryptor
import org.apache.poi.poifs.filesystem.POIFSFileSystem

final class WordRejectionFixtures {
    private static final int LOCAL_HEADER_NAME_OFFSET = 30

    private WordRejectionFixtures() {}

    static byte[] plainText() {
        'Notes stay valid in full.'.getBytes(StandardCharsets.UTF_8)
    }

    static byte[] zipOfTextFile() {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        new ZipOutputStream(output).withCloseable { zip ->
            zip.putNextEntry(new ZipEntry('sample.txt'))
            zip.write(plainText())
            zip.closeEntry()
        }
        output.toByteArray()
    }

    static byte[] passwordProtected(byte[] document, String password) {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        new POIFSFileSystem().withCloseable { fileSystem ->
            Encryptor encryptor = new EncryptionInfo(EncryptionMode.agile).getEncryptor()
            encryptor.confirmPassword(password)
            encryptor.getDataStream(fileSystem).withCloseable { it.write(document) }
            fileSystem.writeFilesystem(output)
        }
        output.toByteArray()
    }

    static byte[] stored(byte[] archive) {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        new ZipInputStream(new ByteArrayInputStream(archive)).withCloseable { input ->
            new ZipOutputStream(output).withCloseable { zip ->
                ZipEntry entry
                while ((entry = input.nextEntry) != null) {
                    byte[] content = input.readAllBytes()
                    CRC32 checksum = new CRC32()
                    checksum.update(content)
                    ZipEntry copy = new ZipEntry(entry.name)
                    copy.method = ZipEntry.STORED
                    copy.size = content.length
                    copy.compressedSize = content.length
                    copy.crc = checksum.value
                    zip.putNextEntry(copy)
                    zip.write(content)
                    zip.closeEntry()
                }
            }
        }
        output.toByteArray()
    }

    static byte[] withAliasedMainPart(byte[] archive) {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        new ZipInputStream(new ByteArrayInputStream(archive)).withCloseable { input ->
            new ZipOutputStream(output).withCloseable { zip ->
                ZipEntry entry
                while ((entry = input.nextEntry) != null) {
                    byte[] content = input.readAllBytes()
                    zip.putNextEntry(new ZipEntry(entry.name))
                    zip.write(content)
                    zip.closeEntry()
                    if (entry.name == 'word/document.xml') {
                        zip.putNextEntry(new ZipEntry('word/Document.xml'))
                        zip.write(content)
                        zip.closeEntry()
                    }
                }
            }
        }
        output.toByteArray()
    }

    static byte[] withMismatchedLocalName(byte[] archive) {
        byte[] changed = archive.clone()
        changed[LOCAL_HEADER_NAME_OFFSET] = (byte) '#'
        changed
    }

    static long expandedBytes(byte[] archive) {
        long total = 0
        new ZipInputStream(new ByteArrayInputStream(archive)).withCloseable { input ->
            while (input.nextEntry != null) total += input.readAllBytes().length
        }
        total
    }

    static int partCount(byte[] archive) {
        int count = 0
        new ZipInputStream(new ByteArrayInputStream(archive)).withCloseable { input ->
            while (input.nextEntry != null) count++
        }
        count
    }
}
