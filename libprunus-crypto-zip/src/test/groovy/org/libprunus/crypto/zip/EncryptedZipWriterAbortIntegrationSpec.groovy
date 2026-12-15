package org.libprunus.crypto.zip

import static java.util.logging.Level.FINE
import static org.libprunus.crypto.zip.ZipEncryption.AES_256
import static org.libprunus.crypto.zip.fixture.ZipArchives.*
import static org.libprunus.crypto.zip.fixture.ZipTestValues.*

import java.nio.file.Path
import org.libprunus.crypto.SecretText
import org.libprunus.crypto.zip.fixture.CloseCountingOutputStream
import org.libprunus.crypto.zip.fixture.FailingInputStream
import org.libprunus.crypto.zip.fixture.JulRefusalLog
import org.libprunus.crypto.zip.fixture.TrackingInputStream
import spock.lang.Specification
import spock.lang.TempDir

class EncryptedZipWriterAbortIntegrationSpec extends Specification {
    @TempDir
    Path directory

    private final List<SecretText> ownedSecrets = []

    def cleanup() {
        ownedSecrets*.close()
    }

    def "aborts without writing a central directory and preserves the borrowed password and input"() {
        given:
        def target = new CloseCountingOutputStream()
        def writer = openWriter(target, encryption, ownedSecrets)
        def password = ownedSecrets.first()
        def input = new TrackingInputStream(textContent())
        prepare(writer, input, phase)
        byte[] prefix = target.toByteArray()
        def log = new JulRefusalLog()

        when:
        writer.abort()

        then:
        verifyAll {
            target.closes == 1
            target.toByteArray() == prefix
            !input.closed
            password.reveal { char[] characters -> Arrays.equals(characters, PASSWORD.toCharArray()) }
            log.events().isEmpty()
        }

        cleanup:
        log?.close()

        where:
        [encryption, phase] << [ZipEncryption.values().toList(), AbortPhase.values().toList()].combinations()
    }

    def "reports the target close failure from abort without attempting a directory write or closing the borrowed password"() {
        given:
        def failure = new IOException(TARGET_FAILURE_MESSAGE)
        def target = new CloseCountingOutputStream(closeFailure: failure)
        def writer = openWriter(target, encryption, ownedSecrets)
        def password = ownedSecrets.first()
        writer.add("one.txt", MODIFIED, new ByteArrayInputStream(textContent()))
        byte[] prefix = target.toByteArray()
        def log = new JulRefusalLog()

        when:
        writer.abort()

        then:
        def propagated = thrown(IOException)
        verifyAll {
            propagated.is(failure)
            target.toByteArray() == prefix
            target.closes == 1
            password.reveal { char[] characters -> Arrays.equals(characters, PASSWORD.toCharArray()) }
            log.events().isEmpty()
        }

        cleanup:
        log?.close()

        where:
        encryption << ZipEncryption.values()
    }

    def "keeps the target unchanged when closing and aborting again after abort with close failure #closeFails"() {
        given:
        def closeFailure = closeFails ? new IOException(TARGET_FAILURE_MESSAGE) : null
        def target = new CloseCountingOutputStream(closeFailure: closeFailure)
        def writer = openWriter(target, encryption, ownedSecrets)
        writer.add("one.txt", MODIFIED, new ByteArrayInputStream(textContent()))
        byte[] prefix = target.toByteArray()
        try {
            writer.abort()
        } catch (IOException failure) {
            assert failure.is(closeFailure)
        }
        def log = new JulRefusalLog()

        when:
        writer.close()
        writer.abort()

        then:
        verifyAll {
            target.closes == 1
            Arrays.equals(target.toByteArray(), prefix)
            log.events().isEmpty()
        }

        cleanup:
        log?.close()

        where:
        [encryption, closeFails] << [ZipEncryption.values().toList(), [false, true]].combinations()
    }

    def "keeps a completed archive and its target unchanged when aborted after close"() {
        given:
        def target = new CloseCountingOutputStream()
        def writer = openWriter(target, encryption, ownedSecrets)
        writer.add("one.txt", MODIFIED, new ByteArrayInputStream(textContent()))
        writer.close()
        byte[] completed = target.toByteArray()

        when:
        writer.abort()

        then:
        verifyAll {
            target.closes == 1
            Arrays.equals(target.toByteArray(), completed)
            readBack(directory, target.toByteArray(), PASSWORD)["one.txt"] == textContent()
        }

        where:
        encryption << ZipEncryption.values()
    }

    def "refuses add after abort as closed without reading or writing"() {
        given:
        def target = new CloseCountingOutputStream()
        def writer = openWriter(target, AES_256, ownedSecrets)
        writer.abort()
        def later = new TrackingInputStream(textContent())
        def log = new JulRefusalLog()

        when:
        writer.add("later.txt", MODIFIED, later)

        then:
        def refused = thrown(IllegalStateException)
        verifyAll {
            refused.message == CLOSED_MESSAGE
            later.available() == textContent().length
            !later.closed
            target.size() == 0
            log.events() == [[FINE, "ZIP write refused: rule=writer-state operation=add", null]]
        }

        cleanup:
        log?.close()
    }

    private static void prepare(EncryptedZipWriter writer, TrackingInputStream input, AbortPhase phase) {
        switch (phase) {
            case AbortPhase.EMPTY -> {}
            case AbortPhase.BETWEEN_ENTRIES -> writer.add("one.txt", MODIFIED, input)
            case AbortPhase.FAILED -> {
                def failure = new IOException(CONTENT_FAILURE_MESSAGE)
                assert failAdd(writer, new FailingInputStream(failure)).is(failure)
            }
        }
    }

    private enum AbortPhase {
        BETWEEN_ENTRIES,
        EMPTY,
        FAILED
    }
}
