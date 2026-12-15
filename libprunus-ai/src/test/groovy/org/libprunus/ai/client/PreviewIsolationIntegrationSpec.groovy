package org.libprunus.ai.client

import static org.libprunus.ai.observation.PreviewScanBoundary.*

import org.libprunus.ai.observation.PreviewObservation
import org.libprunus.ai.observation.PreviewScanResult
import org.libprunus.ai.observation.PreviewScanner
import org.libprunus.ai.observation.fixture.RecordingScan
import spock.lang.Specification

class PreviewIsolationIntegrationSpec extends Specification {

    def "changing only the second increment stops one scanner session and leaves a second exchange usable"() {
        given:
        def stoppedEvents = []
        def healthyEvents = []
        def openedScans = []
        PreviewScanner hostScanner = {
            def pending = new StringBuilder()
            def releases = [5, 'restraint'.length(), ' clean later'.length(), 0].iterator()
            def scan = new RecordingScan({ suffix, boundary ->
                pending.append(suffix)
                if (pending.toString().contains('restricted')) {
                    return new PreviewScanResult.Stop()
                }
                int length = releases.next()
                pending.delete(0, length)
                new PreviewScanResult.Release(length)
            })
            openedScans << scan
            scan
        }
        def stopped = PreviewProcessor.open(PreviewOptions.builder({ stoppedEvents << it }).scanner(hostScanner).build(), 32)
        PreviewProcessor healthy = null

        when:
        healthy = PreviewProcessor.open(PreviewOptions.builder({ healthyEvents << it }).scanner(hostScanner).build(), 32)
        stopped.accept('safe restr')
        healthy.accept('safe restr')
        def stoppedAfterFirst = stoppedEvents.toList()
        def healthyAfterFirst = healthyEvents.toList()
        stopped.accept('icted')
        healthy.accept('aint')
        stopped.accept('clean later')
        healthy.accept(' clean later')
        stopped.end()
        healthy.end()
        stopped.close()
        healthy.close()

        then:
        verifyAll {
            stoppedAfterFirst == [new PreviewObservation.Released(1, 'safe ')]
            healthyAfterFirst == [new PreviewObservation.Released(1, 'safe ')]
            stoppedEvents == [new PreviewObservation.Released(1, 'safe '), new PreviewObservation.ScanStopped()]
            healthyEvents == [new PreviewObservation.Released(1, 'safe '),
                new PreviewObservation.Released(2, 'restraint'), new PreviewObservation.Released(3, ' clean later'),
                new PreviewObservation.Ended()]
            openedScans*.checks == [
                [['safe restr', INCREMENT], ['icted', INCREMENT]],
                [['safe restr', INCREMENT], ['aint', INCREMENT], [' clean later', INCREMENT], ['', END]]
            ]
            openedScans*.closes == [1, 1]
        }

        cleanup:
        stopped?.close()
        healthy?.close()
    }

    def "an observer that throws closes its outlet once and the serialized source can continue"() {
        given:
        def attempted = []
        def scan = new RecordingScan({ text, boundary -> new PreviewScanResult.Release(text.length()) })
        def verified = new StringBuilder()
        def options = PreviewOptions.builder({
            attempted << it
            throw new IllegalStateException('observer unavailable')
        }).scanner({ scan }).build()
        def preview = PreviewProcessor.open(options, 32)

        when:
        ['first', ' continued'].each {
            preview.accept(it)
            verified.append(it)
        }
        preview.end()
        preview.close()

        then:
        verifyAll {
            attempted == [new PreviewObservation.Released(1, 'first')]
            scan.checks == [['first', INCREMENT]]
            scan.closes == 1
            verified.toString() == 'first continued'
        }

        cleanup:
        preview?.close()
    }

    def "each opened scanner is closed exactly once across terminal paths"() {
        given:
        def attempted = []
        def openedScans = []
        def options = PreviewOptions.builder({
            attempted << it
            if (observerFails) {
                throw new IllegalStateException('observer unavailable')
            }
        }).scanner({
            def scan = new RecordingScan({ text, boundary -> decision })
            openedScans << scan
            scan
        }).build()
        def preview = PreviewProcessor.open(options, 32)
        def closesAtOpen = openedScans*.closes

        when:
        preview.accept('note')
        def closesAfterIncrement = openedScans*.closes
        finish.terminate(preview)
        def closesAtTermination = openedScans*.closes
        preview.accept('later')
        preview.end()
        preview.close()
        preview.close()

        then:
        verifyAll {
            closesAtOpen == [0]
            closesAfterIncrement == [closedOnIncrement]
            closesAtTermination == [1]
            openedScans*.closes == [1]
            openedScans*.checks == [checks]
            attempted == [observation]
        }

        cleanup:
        preview?.close()

        where:
        scenario           | decision                         | observerFails | finish         || closedOnIncrement | observation                                | checks
        'clean end'        | new PreviewScanResult.Release(0) | false         | Finish.END   || 0                 | new PreviewObservation.Ended()            | [['note', INCREMENT], ['', END]]
        'scan stop'        | new PreviewScanResult.Stop()     | false         | Finish.END   || 1                 | new PreviewObservation.ScanStopped()       | [['note', INCREMENT]]
        'observer failure' | new PreviewScanResult.Release(4) | true          | Finish.END   || 1                 | new PreviewObservation.Released(1, 'note') | [['note', INCREMENT]]
        'early close'      | new PreviewScanResult.Release(0) | false         | Finish.CLOSE || 0                 | new PreviewObservation.Interrupted()      | [['note', INCREMENT]]
    }

    def "release sequence precedes the single terminal on a serialized feed"() {
        given:
        def events = []
        def scan = new RecordingScan({ text, boundary ->
            new PreviewScanResult.Release(boundary == END ? 4 : 5)
        })
        def options = PreviewOptions.builder({ events << it }).scanner({ scan }).build()
        def preview = PreviewProcessor.open(options, 32)

        when:
        preview.accept('safe tail')
        def beforeEnd = events.toList()
        preview.end()
        preview.accept('later')
        preview.end()
        preview.close()

        then:
        verifyAll {
            beforeEnd == [new PreviewObservation.Released(1, 'safe ')]
            events == [new PreviewObservation.Released(1, 'safe '), new PreviewObservation.Released(2, 'tail'),
                new PreviewObservation.Ended()]
        }

        cleanup:
        preview?.close()
    }

    private enum Finish {
        END, CLOSE

        void terminate(PreviewProcessor preview) {
            switch (this) {
                case END:
                    preview.end()
                    return
                case CLOSE:
                    preview.close()
                    return
            }
            throw new AssertionError(this)
        }
    }
}
