package org.libprunus.crypto.zip

import static org.libprunus.crypto.zip.ZipEncryption.AES_256
import static org.libprunus.crypto.zip.fixture.ZipArchives.*
import static org.libprunus.crypto.zip.fixture.ZipTestValues.*

import org.libprunus.crypto.SecretText
import org.libprunus.crypto.zip.fixture.FailingInputStream
import org.libprunus.crypto.zip.fixture.FailingOutputStream
import org.libprunus.crypto.zip.fixture.RecordingOutputStream
import org.libprunus.crypto.zip.fixture.TrackingInputStream
import spock.lang.Specification

class EncryptedZipWriterFailureIntegrationSpec extends Specification {

    private static final int TARGET_BYTE_LIMIT = 16
    private static final List<Throwable> CONTENT_FAILURES = [
        new IOException(CONTENT_FAILURE_MESSAGE),
        new ArithmeticException(CONTENT_FAILURE_MESSAGE),
        new AssertionError(CONTENT_FAILURE_MESSAGE)
    ]
    private static final List<Throwable> TARGET_FAILURES = [
        new IOException(TARGET_FAILURE_MESSAGE),
        new ArithmeticException(TARGET_FAILURE_MESSAGE),
        new AssertionError(TARGET_FAILURE_MESSAGE)
    ]

    private final List<SecretText> ownedSecrets = []

    def cleanup() {
        ownedSecrets*.close()
    }

    private EncryptedZipWriter writerTo(OutputStream target) {
        openWriter(target, AES_256, ownedSecrets)
    }

    def "add rethrows the #failure.class.simpleName of a failing content stream unchanged and leaves the target open"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target)

        when:
        writer.add("broken.bin", MODIFIED, new FailingInputStream(failure))

        then:
        def propagated = thrown(Throwable)
        verifyAll {
            propagated.is(failure)
            !target.closed
        }

        where:
        failure << CONTENT_FAILURES
    }

    def "add after the #failure.class.simpleName of a failing content stream is refused as failed, never reads the new content and writes nothing more"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target)
        def earlier = failAdd(writer, new FailingInputStream(failure))
        def writtenBefore = target.size()
        def content = new TrackingInputStream(textContent())

        when:
        writer.add("after.txt", MODIFIED, content)

        then:
        def exception = thrown(IllegalStateException)
        verifyAll {
            earlier.is(failure)
            exception.message == FAILED_MESSAGE
            content.available() == textContent().length
            target.size() == writtenBefore
        }

        where:
        failure << CONTENT_FAILURES
    }

    def "add rethrows the #failure.class.simpleName of a target that fails early unchanged and leaves the target open"() {
        given:
        def target = new FailingOutputStream(TARGET_BYTE_LIMIT, failure)
        def writer = writerTo(target)

        when:
        writer.add("big.bin", MODIFIED, new ByteArrayInputStream(incompressibleContent()))

        then:
        def propagated = thrown(Throwable)
        verifyAll {
            propagated.is(failure)
            !target.closed
        }

        where:
        failure << TARGET_FAILURES
    }

    def "add after the #failure.class.simpleName of a failing target is refused as failed and attempts no further write"() {
        given:
        def target = new FailingOutputStream(TARGET_BYTE_LIMIT, failure)
        def writer = writerTo(target)
        def earlier = failAdd(writer, new ByteArrayInputStream(incompressibleContent()))
        def rejectedBefore = target.rejectedWrites
        def writtenBefore = target.written

        when:
        writer.add("after.txt", MODIFIED, new ByteArrayInputStream(textContent()))

        then:
        def exception = thrown(IllegalStateException)
        verifyAll {
            earlier.is(failure)
            exception.message == FAILED_MESSAGE
            target.rejectedWrites == rejectedBefore
            target.written == writtenBefore
        }

        where:
        failure << TARGET_FAILURES
    }

    def "close after the #failure.class.simpleName of a failing content stream throws nothing, closes the target and writes no central directory"() {
        given:
        def target = new RecordingOutputStream()
        def writer = writerTo(target)
        def earlier = failAdd(writer, new FailingInputStream(failure))
        def writtenBefore = target.size()

        when:
        writer.close()

        then:
        noExceptionThrown()
        verifyAll {
            earlier.is(failure)
            target.closed
            target.size() == writtenBefore
        }

        where:
        failure << CONTENT_FAILURES
    }

    def "close after the #failure.class.simpleName of a failing target throws nothing, closes the target and attempts no further write"() {
        given:
        def target = new FailingOutputStream(TARGET_BYTE_LIMIT, failure)
        def writer = writerTo(target)
        def earlier = failAdd(writer, new ByteArrayInputStream(incompressibleContent()))
        def rejectedBefore = target.rejectedWrites
        def writtenBefore = target.written

        when:
        writer.close()

        then:
        noExceptionThrown()
        verifyAll {
            earlier.is(failure)
            target.closed
            target.rejectedWrites == rejectedBefore
            target.written == writtenBefore
        }

        where:
        failure << TARGET_FAILURES
    }

    def "close after the #failure.class.simpleName of a failing content stream leaves the borrowed password open so it still yields its characters"() {
        given:
        def writer = writerTo(new RecordingOutputStream())
        def password = ownedSecrets.first()
        failAdd(writer, new FailingInputStream(failure))

        when:
        writer.close()

        then:
        verifyAll {
            password.length() == PASSWORD.length()
            password.reveal { char[] characters -> new String(characters) } == PASSWORD
        }

        where:
        failure << CONTENT_FAILURES
    }

    def "close after the #failure.class.simpleName of a failing target leaves the borrowed password open so it still yields its characters"() {
        given:
        def writer = writerTo(new FailingOutputStream(TARGET_BYTE_LIMIT, failure))
        def password = ownedSecrets.first()
        failAdd(writer, new ByteArrayInputStream(incompressibleContent()))

        when:
        writer.close()

        then:
        verifyAll {
            password.length() == PASSWORD.length()
            password.reveal { char[] characters -> new String(characters) } == PASSWORD
        }

        where:
        failure << TARGET_FAILURES
    }
}
