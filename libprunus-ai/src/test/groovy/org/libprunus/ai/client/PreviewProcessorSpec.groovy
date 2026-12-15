package org.libprunus.ai.client

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.observation.PreviewScanBoundary.*

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.observation.PreviewObservation
import org.libprunus.ai.observation.PreviewScan
import org.libprunus.ai.observation.PreviewScanResult
import org.libprunus.ai.observation.fixture.RecordingScan
import spock.lang.Specification

class PreviewProcessorSpec extends Specification {

    private final RefusalLogCapture log = new RefusalLogCapture(PreviewObservation.packageName)

    def cleanup() {
        log.close()
    }

    def "an omitted scanner stops at session start before any text can be observed"() {
        given:
        def events = []
        def options = PreviewOptions.builder({ events << it }).build()

        when:
        def preview = PreviewProcessor.open(options, 32)
        def startup = events.toList()
        preview.accept('safe')
        preview.end()
        preview.close()

        then:
        startup == [new PreviewObservation.ScanStopped()]
        events == startup

        cleanup:
        preview?.close()
    }

    def "a scanner open failure interrupts at startup without attempting to check an increment"() {
        given:
        def events = []
        int opens = 0
        def options = PreviewOptions.builder({ events << it }).scanner({
            opens++
            throw new IllegalStateException('scanner unavailable')
        }).build()

        when:
        def preview = PreviewProcessor.open(options, 32)
        preview.accept('safe')
        preview.end()
        preview.close()

        then:
        opens == 1
        events == [new PreviewObservation.Interrupted()]

        cleanup:
        preview?.close()
    }

    def "a supplementary character releases as two UTF-16 units within its exact UTF-8 byte bound"() {
        given:
        def events = []
        def scan = new RecordingScan({ text, boundary -> new PreviewScanResult.Release(text.length()) })
        def preview = processor(events, scan, 4)

        when:
        preview.accept('🌍')
        preview.accept('reef')
        preview.end()
        preview.close()

        then:
        verifyAll {
            events == [new PreviewObservation.Released(1, '🌍'), new PreviewObservation.Released(2, 'reef'),
                new PreviewObservation.Ended()]
            scan.checks == [['🌍', INCREMENT], ['reef', INCREMENT], ['', END]]
            scan.closes == 1
        }

        cleanup:
        preview?.close()
    }

    def "releasing a #releasedUnits unit prefix restores exactly its UTF-8 budget before the next increment"() {
        given:
        def events = []
        def prefixAndSuffix = 'aé東🪁z'
        def scan = new RecordingScan({ text, boundary ->
            if (text == prefixAndSuffix) {
                return new PreviewScanResult.Release(releasedUnits)
            }
            new PreviewScanResult.Release(text.length() + 1)
        })
        def preview = processor(events, scan, 11)
        preview.accept(prefixAndSuffix)

        when:
        preview.accept(next)

        then:
        verifyAll {
            events == expectedEvents
            scan.checks == expectedChecks
        }

        cleanup:
        preview?.close()

        where:
        releasedUnits | next           || expectedEvents                                                                  | expectedChecks
        0             | 'v'            || [new PreviewObservation.Interrupted()]                                          | [['aé東🪁z', INCREMENT]]
        5             | '🪁水ér'       || [new PreviewObservation.Released(1, 'aé東🪁'), new PreviewObservation.Released(2, 'z🪁水ér')] | [['aé東🪁z', INCREMENT], ['🪁水ér', INCREMENT]]
        5             | '🪁水érr'      || [new PreviewObservation.Released(1, 'aé東🪁'), new PreviewObservation.Interrupted()]          | [['aé東🪁z', INCREMENT]]
    }

    def "a release length of #length stops before splitting or exceeding the pending text"() {
        given:
        def events = []
        def scan = new RecordingScan({ text, boundary -> new PreviewScanResult.Release(length) })
        def preview = processor(events, scan, 12)

        when:
        preview.accept('🌍')
        preview.accept('later')
        preview.end()
        preview.close()

        then:
        verifyAll {
            events == [new PreviewObservation.ScanStopped()]
            scan.checks == [['🌍', INCREMENT]]
            scan.closes == 1
        }

        cleanup:
        preview?.close()

        where:
        length << [1, 3]
    }

    def "a #reason interrupts before new text reaches the scanner and closes once"() {
        given:
        def events = []
        def scan = new RecordingScan({ text, boundary -> new PreviewScanResult.Release(0) })
        def preview = processor(events, scan, 4)

        when:
        preview.accept('x')
        preview.accept(invalid)
        preview.accept('ok')
        preview.end()
        preview.close()

        then:
        verifyAll {
            events == [new PreviewObservation.Interrupted()]
            scan.checks == [['x', INCREMENT]]
            scan.closes == 1
        }

        cleanup:
        preview?.close()

        where:
        reason                            | invalid
        'first excess pending UTF-8 byte' | '🌍'
        'lone high surrogate'             | new String([0xD83C as char] as char[])
        'lone low surrogate'              | new String([0xDF52 as char] as char[])
    }

    def "a scanner check failure interrupts without publishing pending or subsequent text"() {
        given:
        def events = []
        def scan = new RecordingScan({ text, boundary ->
            throw new IllegalStateException('scanner unavailable')
        })
        def preview = processor(events, scan, 32)

        when:
        preview.accept('pending')
        preview.accept('later')
        preview.end()
        preview.close()

        then:
        verifyAll {
            events == [new PreviewObservation.Interrupted()]
            scan.checks == [['pending', INCREMENT]]
            scan.closes == 1
        }

        cleanup:
        preview?.close()
    }

    def "each increment sends only new text while release counts include withheld text"() {
        given:
        def events = []
        def scan = new RecordingScan({ text, boundary -> new PreviewScanResult.Release(5) })
        def preview = processor(events, scan, 32)

        when:
        preview.accept('safe tail')
        preview.accept(' notes')
        preview.accept(' here')

        then:
        verifyAll {
            scan.checks == [['safe tail', INCREMENT], [' notes', INCREMENT], [' here', INCREMENT]]
            events == [new PreviewObservation.Released(1, 'safe '), new PreviewObservation.Released(2, 'tail '),
                new PreviewObservation.Released(3, 'notes')]
        }

        cleanup:
        preview?.close()
    }

    def "END supplies no new text and can release a prefix of the withheld text"() {
        given:
        def events = []
        def scan = new RecordingScan({ text, boundary ->
            new PreviewScanResult.Release(boundary == INCREMENT ? 5 : 3)
        })
        def preview = processor(events, scan, 32)

        when:
        preview.accept('safe tail')
        preview.end()
        preview.accept('later')
        preview.close()

        then:
        verifyAll {
            events == [new PreviewObservation.Released(1, 'safe '), new PreviewObservation.Released(2, 'tai'),
                new PreviewObservation.Ended()]
            scan.checks == [['safe tail', INCREMENT], ['', END]]
            scan.closes == 1
        }

        cleanup:
        preview?.close()
    }

    def "closing before end discards pending text and closes the scanner exactly once"() {
        given:
        def events = []
        def scan = new RecordingScan({ text, boundary -> new PreviewScanResult.Release(0) })
        def preview = processor(events, scan, 32)

        when:
        preview.accept('withheld')
        preview.close()
        preview.end()
        preview.accept('later')
        preview.close()

        then:
        verifyAll {
            events == [new PreviewObservation.Interrupted()]
            scan.checks == [['withheld', INCREMENT]]
            scan.closes == 1
        }

        cleanup:
        preview?.close()
    }

    def "preview startup refuses #scenario with one sanitized DEBUG event and delivers a single terminal during open"() {
        given:
        def observations = []
        boolean openReturned = false
        def deliveryAfterOpen = []
        def options = PreviewOptions.builder({
            observations << it
            deliveryAfterOpen << openReturned
        })
        if (installed) {
            options.scanner({
                if (openThrows) {
                    throw new IllegalStateException(PROBE)
                }
                null
            })
        }

        when:
        def preview = PreviewProcessor.open(options.build(), 64)
        openReturned = true
        preview.accept(PROBE)
        preview.end()

        then:
        observations == [terminal]
        deliveryAfterOpen == [false]
        log.assertRefusal(rule.label(), subject)

        cleanup:
        preview?.close()

        where:
        scenario         | installed | openThrows || terminal                             | rule                      | subject
        'absent scanner' | false     | false      || new PreviewObservation.ScanStopped() | RefusalRule.NOT_CONFIGURED | 'scanner missing'
        'open throws'    | true      | true       || new PreviewObservation.Interrupted() | RefusalRule.FAILED         | 'scanner open'
        'open is null'   | true      | false      || new PreviewObservation.Interrupted() | RefusalRule.FAILED         | 'scanner open'
    }

    def "a preview byte limit of #limit refuses before scanner startup or observation"() {
        given:
        def observations = []
        def opens = []
        def options = PreviewOptions.builder({ observations << it }).scanner({
            opens << PROBE
            null
        }).build()

        when:
        PreviewProcessor.open(options, limit)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Preview byte limit must be nonnegative'
        opens.isEmpty()
        observations.isEmpty()
        log.assertRefusal(RefusalRule.NONNEGATIVE.label(), 'preview byte limit')

        where:
        limit << [-1, Integer.MIN_VALUE]
    }

    def "preview input refuses #scenario with one DEBUG event and no delivery"() {
        given:
        def observations = []
        def scan = new RecordingScan({ text, boundary -> new PreviewScanResult.Release(0) })
        def preview = processor(observations, scan, capacity)

        when:
        preview.accept(input)
        preview.accept(PROBE)
        preview.end()

        then:
        observations == [new PreviewObservation.Interrupted()]
        scan.checks.isEmpty()
        scan.closes == 1
        log.assertRefusal(rule, 'preview text')

        cleanup:
        preview?.close()

        where:
        scenario              | capacity            | input                                           || rule
        'UTF-8 byte overflow' | PROBE.length() - 1 | PROBE                                          || RefusalRule.LIMIT_EXCEEDED.label()
        'malformed UTF-16'    | 64                  | PROBE + new String([0xD83C as char] as char[]) || RefusalRule.UNPAIRED_SURROGATE.label()
    }

    def "scanner checking refuses #scenario with one sanitized DEBUG event"() {
        given:
        def observations = []
        def scan = new RecordingScan({ text, boundary ->
            if (checkThrows) {
                throw new IllegalStateException(text)
            }
            decision
        })
        def preview = processor(observations, scan, 64)

        when:
        preview.accept(PROBE)
        preview.end()

        then:
        observations == [terminal]
        scan.checks == [[PROBE, INCREMENT]]
        scan.closes == 1
        log.assertRefusal(RefusalRule.INCREMENT.label(), rule)

        cleanup:
        preview?.close()

        where:
        scenario             | checkThrows | decision                     || terminal                             | rule
        'check throws'       | true        | null                         || new PreviewObservation.Interrupted() | 'scanner check'
        'check returns null' | false       | null                         || new PreviewObservation.Interrupted() | 'scanner check'
        'scanner stops'      | false       | new PreviewScanResult.Stop() || new PreviewObservation.ScanStopped() | 'scanner stop'
    }

    def "invalid scanner release #scenario stops preview with one sanitized DEBUG event"() {
        given:
        def observations = []
        def input = '🌍' + PROBE
        def scan = new RecordingScan({ text, boundary -> new PreviewScanResult.Release(length) })
        def preview = processor(observations, scan, 64)

        when:
        preview.accept(input)
        preview.end()

        then:
        observations == [new PreviewObservation.ScanStopped()]
        scan.checks == [[input, INCREMENT]]
        scan.closes == 1
        log.assertRefusal(RefusalRule.INVALID_CHARACTER_BOUNDARY.label(), 'scanner release')

        cleanup:
        preview?.close()

        where:
        scenario               | length
        'negative length'      | -1
        'split surrogate pair' | 1
        'beyond pending text'  | PROBE.length() + 3
    }

    def "observer failure during #stage preserves the attempted observations and logs one sanitized DEBUG event"() {
        given:
        def attempted = []
        def scan = new RecordingScan({ text, boundary ->
            new PreviewScanResult.Release(onRelease ? text.length() : 0)
        })
        def options = PreviewOptions.builder({
            attempted << it
            throw new IllegalStateException(PROBE)
        }).scanner({ scan }).build()
        def preview = PreviewProcessor.open(options, 64)

        when:
        preview.accept(PROBE)
        preview.end()
        preview.close()

        then:
        attempted == [observation]
        scan.closes == 1
        log.assertRefusal(rule, 'preview observer')

        cleanup:
        preview?.close()

        where:
        stage      | onRelease || observation | rule
        'release'  | true      || new PreviewObservation.Released(1, PROBE) | RefusalRule.RELEASE_DELIVERY_FAILED.label()
        'terminal' | false     || new PreviewObservation.Ended() | RefusalRule.TERMINAL_DELIVERY_FAILED.label()
    }

    def "scanner close failure preserves the terminal observation and logs one sanitized DEBUG event"() {
        given:
        def observations = []
        int closes = 0
        def scan = [
            check: { text, boundary -> new PreviewScanResult.Release(0) },
            close: {
                closes++
                throw new IllegalStateException(PROBE)
            }
        ] as PreviewScan
        def options = PreviewOptions.builder({ observations << it }).scanner({ scan }).build()
        def preview = PreviewProcessor.open(options, 64)

        when:
        preview.accept(PROBE)
        preview.end()
        preview.close()

        then:
        observations == [new PreviewObservation.Ended()]
        closes == 1
        log.assertRefusal(RefusalRule.FAILED.label(), 'scanner close')

        cleanup:
        preview?.close()
    }

    def "valid preview emits its text and terminal observation without a refusal event"() {
        given:
        def observations = []
        def scan = new RecordingScan({ text, boundary -> new PreviewScanResult.Release(text.length()) })
        def preview = processor(observations, scan, 64)

        when:
        preview.accept(PROBE)
        preview.end()
        preview.close()

        then:
        observations == [new PreviewObservation.Released(1, PROBE), new PreviewObservation.Ended()]
        scan.closes == 1
        log.events.isEmpty()

        cleanup:
        preview?.close()
    }

    private static PreviewProcessor processor(List<PreviewObservation> events, RecordingScan scan, int bytes) {
        PreviewProcessor.open(PreviewOptions.builder({ events << it }).scanner({ scan }).build(), bytes)
    }
}
