package org.libprunus.ai.client

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.observation.PreviewObserver
import org.libprunus.ai.observation.PreviewScanResult
import org.libprunus.ai.observation.PreviewScanner
import org.libprunus.ai.observation.fixture.RecordingScan
import spock.lang.Specification

class PreviewOptionsSpec extends Specification {

    def "named options retain the observer and allow a scanner to be configured or omitted"() {
        given:
        def log = new RefusalLogCapture(PreviewObserver.packageName)
        def deliveries = []
        def opens = []
        PreviewObserver observer = { deliveries << it }
        PreviewScanner scanner = {
            opens << PROBE
            new RecordingScan({ text, boundary -> new PreviewScanResult.Release(0) })
        }

        when:
        def builder = PreviewOptions.builder(observer)
        def options = configuration.apply(builder, scanner).build()

        then:
        verifyAll {
            options.observer().is(observer)
            (options.scanner() != null) == retainsScanner
            options.scanner() == null || options.scanner().is(scanner)
            opens.isEmpty()
            deliveries.isEmpty()
            log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        configuration            || retainsScanner
        ScannerConfiguration.OMIT || false
        ScannerConfiguration.SET  || true
    }

    def "preview options refuse a missing observer with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(PreviewObserver.packageName)

        when:
        PreviewOptions.builder(null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Preview observer is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'preview observer')

        cleanup:
        log?.close()
    }

    def "preview options refuse a missing scanner and preserve the configured scanner"() {
        given:
        def deliveries = []
        def opens = []
        PreviewScanner scanner = { opens << PROBE }
        def builder = PreviewOptions.builder({ deliveries << it }).scanner(scanner)
        def log = new RefusalLogCapture(PreviewObserver.packageName)

        when:
        builder.scanner(null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Preview scanner is required'
        builder.build().scanner().is(scanner)
        opens.isEmpty()
        deliveries.isEmpty()
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'preview scanner')

        cleanup:
        log?.close()
    }

    def "preview options refuse a second build without opening the scanner or delivering an observation"() {
        given:
        def deliveries = []
        def opens = []
        PreviewObserver observer = { deliveries << it }
        PreviewScanner scanner = { opens << PROBE }
        def builder = spentBuilder(PreviewOptions.builder(observer).scanner(scanner))
        def log = new RefusalLogCapture(PreviewObserver.packageName)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        verifyAll {
            refusal.message == 'The builder has already been used'
            opens.isEmpty()
            deliveries.isEmpty()
            log.assertRefusal(RefusalRule.BUILDER_LIFECYCLE.label(), 'preview options')
        }

        cleanup:
        log?.close()
    }

    private enum ScannerConfiguration {
        OMIT, SET

        PreviewOptions.Builder apply(PreviewOptions.Builder builder, PreviewScanner scanner) {
            switch (this) {
                case OMIT: return builder
                case SET: return builder.scanner(scanner)
            }
            throw new AssertionError(this)
        }
    }
}
