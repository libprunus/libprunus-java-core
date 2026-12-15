package org.libprunus.ai.request

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withManifestUtf8Bytes
import static org.libprunus.ai.request.fixture.RequestTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.request.fixture.RequestTestData.utf8
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import java.nio.charset.StandardCharsets
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.fixture.ObservedManifestEntries
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class InstructionBindingsSpec extends Specification {
    private static final InstructionVersion KITE = new InstructionVersion('kites/system/1')
    private static final InstructionVersion SAIL = new InstructionVersion('sails/system/1')
    private static final InstructionVersion UNKNOWN = new InstructionVersion('kites/system/2')
    private static final int HALF_BUDGET = Bytes.MAXIMUM_SIZE.intdiv(2)

    def "a manifest retains each version and its UTF-8 bytes after the supplied list changes"() {
        given:
        def entries = [new VersionedText(KITE, 'List kites.'), new VersionedText(KITE, 'List kites.'),
                       new VersionedText(SAIL, 'List sails.')]

        when:
        def manifest = InstructionBindings.of(entries)
        entries[0] = new VersionedText(UNKNOWN, 'Replacement.')

        then:
        verifyAll {
            manifest.utf8(new InstructionVersion('kites/system/1')) == Optional.of(utf8('List kites.'))
            manifest.utf8(SAIL) == Optional.of(utf8('List sails.'))
            manifest.utf8(UNKNOWN).isEmpty()
        }
    }

    def "rejects different UTF-8 bytes for an already bound version"() {
        given:
        def original = new VersionedText(KITE, 'Café')
        def conflict = new VersionedText(KITE, 'Cafe')
        def entries = [original, conflict]

        when:
        InstructionBindings.of(entries)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Instruction version binds different UTF-8 text'
        entries == [original, conflict]
    }

    def "a conflicting version is refused while an installed manifest retains its entries"() {
        given:
        def original = new VersionedText(KITE, 'List kites.')
        def installed = InstructionBindings.of([original])
        def conflict = new VersionedText(KITE, 'List kites.\n')

        when:
        InstructionBindings.of([original, conflict])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Instruction version binds different UTF-8 text'
        verifyAll {
            installed.utf8(UNKNOWN).isEmpty()
            installed.utf8(KITE) == Optional.of(utf8('List kites.'))
        }
    }

    def "the #entry entry accepts the maximum number of manifest entries"() {
        given:
        def bounds = withItems(cap)
        def entries = entriesOfSize(cap)

        when:
        def manifest = entry.invoke({ InstructionBindings.of(entries) }, { InstructionBindings.of(entries, bounds) })

        then:
        verifyAll {
            manifest.utf8(entries.first().version()) == Optional.of(utf8('item 0'))
            manifest.utf8(entries.last().version()) == Optional.of(utf8('item ' + (cap - 1)))
            manifest.utf8(UNKNOWN).isEmpty()
        }


        where:
        entry                              | cap
        ConstructionEntryPoint.DEFAULT    | MAXIMUM_ITEMS
        ConstructionEntryPoint.CONFIGURED | 2
        ConstructionEntryPoint.CONFIGURED | MAXIMUM_ITEMS + 1
    }

    def "the #entry entry rejects the first manifest entry over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def entries = unreadableList(cap + 1)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        entry.invoke({ InstructionBindings.of(entries) }, { InstructionBindings.of(entries, bounds) })

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'instruction manifest')

        cleanup:
        log?.close()

        where:
        entry                              | cap
        ConstructionEntryPoint.DEFAULT    | MAXIMUM_ITEMS
        ConstructionEntryPoint.CONFIGURED | 2
        ConstructionEntryPoint.CONFIGURED | MAXIMUM_ITEMS + 1
    }

    def "accepts repeated text at exactly the aggregate UTF-8 byte limit"() {
        given:
        def repeated = halfBudgetEntry()

        when:
        def manifest = InstructionBindings.of([repeated, repeated])

        then:
        manifest.utf8(KITE).orElseThrow().size() == HALF_BUDGET
        manifest.utf8(UNKNOWN).isEmpty()
    }

    def "counts repeated input entries toward the first byte over the default aggregate UTF-8 limit"() {
        given:
        def repeated = halfBudgetEntry()
        def finalByte = new VersionedText(SAIL, 'x')
        def entries = [repeated, finalByte, repeated]
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        InstructionBindings.of(entries)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Instruction manifest exceeds the UTF-8 byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'instruction manifest')

        cleanup:
        log?.close()
    }

    def "accepts multiple entries at the exact lowered UTF-8 byte limit"() {
        given:
        def bounds = withManifestUtf8Bytes(6)
        def entries = [new VersionedText(KITE, 'é'), new VersionedText(SAIL, '🪁')]

        when:
        def manifest = InstructionBindings.of(entries, bounds)

        then:
        manifest.utf8(KITE) == Optional.of(utf8('é'))
        manifest.utf8(SAIL) == Optional.of(utf8('🪁'))
    }

    def "a repeated equal entry consumes budget and makes the next manifest entry exceed the limit"() {
        given:
        def bounds = withManifestUtf8Bytes(4)
        def entries = [new VersionedText(KITE, 'é'), new VersionedText(KITE, 'é'), new VersionedText(SAIL, 'v')]
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        InstructionBindings.of(entries, bounds)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Instruction manifest exceeds the UTF-8 byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'instruction manifest')

        cleanup:
        log?.close()
    }

    def "a raised aggregate UTF-8 budget admits independently valid multibyte entries above the default"() {
        given:
        def bounds = withManifestUtf8Bytes(33_554_433)
        def first = halfBudgetEntry()
        def second = new VersionedText(SAIL, first.text() + 'v')
        def entries = [first, second]

        when:
        def manifest = InstructionBindings.of(entries, bounds)

        then:
        manifest.utf8(KITE).orElseThrow().size() == HALF_BUDGET
        manifest.utf8(SAIL).orElseThrow().size() == HALF_BUDGET + 1
    }

    def "an explicitly bounded manifest refuses a single multibyte entry one UTF-8 byte over budget"() {
        given:
        def bounds = withManifestUtf8Bytes(Bytes.MAXIMUM_SIZE)
        def entry = new VersionedText(KITE, 'é'.repeat(HALF_BUDGET) + 'v')
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        InstructionBindings.of([entry], bounds)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Instruction manifest exceeds the UTF-8 byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'instruction manifest')

        cleanup:
        log?.close()
    }

    def "rejects an unpaired surrogate in manifest text"() {
        given:
        def text = String.valueOf((char) 0xD800)

        when:
        InstructionBindings.of([new VersionedText(KITE, text)])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Text contains an unpaired surrogate'
    }

    def "preserves UTF-8 code points and line endings through the binding"() {
        given:
        def text = 'é\r\n水\n🪁'
        def expected = Bytes.copyOf(HexFormat.of().parseHex('c3a90d0ae6b0b40af09faa81'))
        def manifest = InstructionBindings.of([new VersionedText(KITE, text)])

        when:
        def bytes = manifest.utf8(KITE).orElseThrow()
        def decoded = StandardCharsets.UTF_8.newDecoder().decode(bytes.asReadOnlyBuffer()).toString()

        then:
        verifyAll {
            bytes == expected
            decoded == text
            bytes != utf8('é\n水\n🪁')
        }
    }

    def "resolves repeated lookups without revisiting deployment entries"() {
        given:
        def entries = new ObservedManifestEntries([new VersionedText(KITE, 'List kites.')])
        def manifest = InstructionBindings.of(entries)
        def readsAfterAssembly = entries.elementReads()

        when:
        def lookups = (1..3).collect { [manifest.utf8(KITE), manifest.utf8(UNKNOWN)] }

        then:
        verifyAll {
            lookups == Collections.nCopies(3, [Optional.of(utf8('List kites.')), Optional.empty()])
            entries.elementReads() == readsAfterAssembly
        }
    }

    private static List<VersionedText> entriesOfSize(int size) {
        (0..<size).collect { new VersionedText(new InstructionVersion('kites/item/' + it), 'item ' + it) }
    }

    private static VersionedText halfBudgetEntry() {
        new VersionedText(KITE, 'é'.repeat(HALF_BUDGET.intdiv(2)))
    }
}
