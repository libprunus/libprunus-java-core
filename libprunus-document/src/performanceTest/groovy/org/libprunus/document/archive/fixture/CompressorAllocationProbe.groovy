package org.libprunus.document.archive.fixture

import static org.libprunus.document.archive.ZipRefusal.*
import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.NamingFixtures.*

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.Deflater
import java.util.zip.ZipOutputStream
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import org.libprunus.crypto.SecretText
import org.libprunus.crypto.zip.EncryptedZipWriter
import org.libprunus.document.archive.ArchiveNames
import org.libprunus.document.archive.ZipArchives
import org.libprunus.document.archive.ZipEncryption
import org.libprunus.document.archive.ZipMember
import org.libprunus.document.archive.ZipRefusal
import org.libprunus.document.archive.ZipResult

final class CompressorAllocationProbe {
    private static final String ALLOCATION_EVENT = "jdk.ObjectAllocationOutsideTLAB"

    static void main(String[] arguments) {
        Path events = Path.of(arguments[0])
        ZipEncryption mode = arguments[1] == "plain" ? null : ZipEncryption.valueOf(arguments[1])
        Set<String> expectedCompressors = (mode == null ? ["zip", "deflater"] : ["encrypted", "deflater"]) as Set
        if (arguments[2] == "calibrate") {
            assert allocations(events) { calibrate(mode) } == expectedCompressors
            return
        }
        def nameBatch = batch(["one.txt", "two.txt"])
        assert write(events: events, names: nameBatch, sizes: [1L, 1L], memberLimit: 2, byteLimit: 2,
                mode: mode, passwordValue: PASSWORD_VALUE, expected: null) == expectedCompressors

        assert write(events: events, names: nameBatch, sizes: [1L], memberLimit: 2, byteLimit: 2,
                mode: mode, passwordValue: PASSWORD_VALUE, expected: MEMBER_BATCH_MISMATCH).isEmpty()
        assert write(events: events, names: nameBatch, sizes: [1L, 1L], memberLimit: 1, byteLimit: 2,
                mode: mode, passwordValue: PASSWORD_VALUE, expected: MEMBER_LIMIT).isEmpty()
        assert write(events: events, names: nameBatch, sizes: [1L, -1L], memberLimit: 2, byteLimit: 2,
                mode: mode, passwordValue: PASSWORD_VALUE, expected: INVALID_MEMBER_SIZE).isEmpty()
        assert write(events: events, names: nameBatch, sizes: [1L, 1L], memberLimit: 2, byteLimit: 1,
                mode: mode, passwordValue: PASSWORD_VALUE, expected: INPUT_LIMIT).isEmpty()
        assert write(events: events, names: nameBatch, sizes: [Long.MAX_VALUE, 1L], memberLimit: 2, byteLimit: Long.MAX_VALUE,
                mode: mode, passwordValue: PASSWORD_VALUE, expected: INPUT_LIMIT).isEmpty()
        if (mode != null) {
            def invalid = mode == ZipEncryption.AES_256 ? INVALID_AES_PASSWORD_VALUE : INVALID_ZIP_CRYPTO_PASSWORD_VALUE
            assert write(events: events, names: nameBatch, sizes: [1L, 1L], memberLimit: 2, byteLimit: 2,
                    mode: mode, passwordValue: invalid, expected: INVALID_PASSWORD).isEmpty()
        }
    }

    private static void calibrate(ZipEncryption mode) {
        def target = new ByteArrayOutputStream()
        if (mode == null) {
            new ZipOutputStream(target).close()
            return
        }
        def encryption = org.libprunus.crypto.zip.ZipEncryption.valueOf(mode.name())
        SecretText.adopt(PASSWORD_VALUE.toCharArray()).withCloseable { password ->
            EncryptedZipWriter.open(target, password, encryption).withCloseable { writer ->
                writer.add("sample.txt", java.time.LocalDateTime.of(2000, 1, 1, 0, 0), source("x"))
            }
        }
    }

    private static Set<String> write(Map<String, ?> options) {
        Path events = options.events
        ArchiveNames.Batch nameBatch = options.names
        List<Long> sizes = options.sizes
        int memberLimit = options.memberLimit
        long byteLimit = options.byteLimit
        ZipEncryption mode = options.mode
        String passwordValue = options.passwordValue
        ZipRefusal expected = options.expected
        def password = passwordValue.toCharArray()
        def inputs = sizes.collect { source("x") }
        def members = sizes.withIndex().collect { size, index -> new ZipMember(size, inputs[index]) }
        def request = request(nameBatch, members, limits(memberLimit, byteLimit), protection(mode, password))
        def target = new ArchiveTarget()
        try {
            def compressors = allocations(events) {
                def result = ZipArchives.write(request, target)
                assert result == (expected == null ? new ZipResult.Written(target.size()) : new ZipResult.Refused(expected))
            }
            if (expected == null) {
                assert inputs*.eofReads.every { it == 1 }
                assert target.size() > 0
            } else {
                assert inputs*.attempts.every { it == 0 }
                assert target.size() == 0
            }
            compressors
        } finally {
            Arrays.fill(password, (char) 0)
        }
    }

    private static Set<String> allocations(Path events, Closure<?> action) {
        Files.deleteIfExists(events)
        new Recording().withCloseable { recording ->
            recording.enable(ALLOCATION_EVENT).withoutStackTrace()
            recording.start()
            action.call()
            recording.stop()
            recording.dump(events)
        }
        long threadId = Thread.currentThread().threadId()
        RecordingFile.readAllEvents(events).findAll { it.thread?.javaThreadId == threadId }.collect { event ->
            def className = event.getClass("objectClass").name
            if (className == Deflater.name) {
                return "deflater"
            }
            if (className == EncryptedZipWriter.name) {
                return "encrypted"
            }
            if ((className == ZipOutputStream.name || className.startsWith("org.libprunus.document.archive.")) &&
                    ZipOutputStream.isAssignableFrom(Class.forName(className, false, CompressorAllocationProbe.classLoader))) {
                return "zip"
            }
            null
        }.findAll().toSet()
    }

}
