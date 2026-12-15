package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.ArchiveReadback.verifyArchive
import static org.libprunus.document.archive.fixture.NamingFixtures.*

import java.nio.file.Path
import java.util.function.BooleanSupplier
import org.libprunus.document.archive.fixture.ArchiveTarget
import spock.lang.Specification
import spock.lang.TempDir

class ZipRequestSpec extends Specification {
    @TempDir
    Path directory

    def "retains the checked name batch member order limits protection and cancellation in the built request"() {
        given:
        def nameBatch = batch(["b.txt", "a.txt"])
        def first = new ZipMember(1, source("y"))
        def second = new ZipMember(1, source("x"))
        def originals = [first, second]
        def caps = limits(2, 2)
        def password = PASSWORD_VALUE.toCharArray()
        def protectedMode = protection(ZipEncryption.AES_256, password)
        BooleanSupplier cancelled = { true }
        def output = new ArchiveTarget()
        def cancelledOutput = new ArchiveTarget()

        when:
        def active = request(names: nameBatch, members: originals, limits: caps, protection: new ZipProtection.None(),
                cancelled: RUNNING)
        originals.reverse(true)
        def cancelledRequest = request(names: nameBatch, members: originals, limits: caps, protection: protectedMode,
                cancelled: cancelled)
        originals.clear()
        def cancelledResult = ZipArchives.write(cancelledRequest, cancelledOutput)
        def activeResult = ZipArchives.write(active, output)

        then:
        verifyAll {
            active.names().names()*.text() == ["b.txt", "a.txt"]
            active.members() == [first, second]
            [active.limits().maximumMembers(), active.limits().maximumInputBytes()] == [2, 2L]
            active.protection() == new ZipProtection.None()
            !active.cancelled().getAsBoolean()
            cancelledRequest.names().names()*.text() == ["b.txt", "a.txt"]
            cancelledRequest.members() == [second, first]
            [cancelledRequest.limits().maximumMembers(), cancelledRequest.limits().maximumInputBytes()] == [2, 2L]
            cancelledRequest.protection().encryption() == ZipEncryption.AES_256
            Arrays.equals(cancelledRequest.protection().password(), password)
            cancelledRequest.cancelled().getAsBoolean()
            cancelledResult == new ZipResult.Cancelled()
            cancelledOutput.size() == 0
            activeResult == new ZipResult.Written(output.size())
            verifyArchive(file: directory.resolve("snapshot.zip"), archive: output.toByteArray(), passwordChars: null, mode: null,
                    names: ["b.txt", "a.txt"], contents: ["y".bytes, "x".bytes]).size() == 2
        }

        cleanup:
        if (password != null) {
            Arrays.fill(password, (char) 0)
        }
    }

    def "snapshots admitted members and preserves the count without reading an oversized list"() {
        given:
        ArchiveNameComparison comparison = { String name -> Optional.of(name.toLowerCase(Locale.ROOT)) }
        def nameBatch = batch(["Second.TXT", "First.TXT"], comparison)
        def originalMembers = [new ZipMember(1, source("b")), new ZipMember(1, source("a"))]
        def members = new ArrayList<>(originalMembers)
        def oversized = new AbstractList<ZipMember>() {
            @Override
            int size() { Integer.MAX_VALUE }

            @Override
            ZipMember get(int index) {
                throw new AssertionError("oversized list must not be traversed")
            }
        }
        def bounds = limits(2, 2)
        def plain = new ZipProtection.None()

        when:
        def admitted = request(nameBatch, members, bounds, plain)
        def overLimit = request(nameBatch, oversized, bounds, plain)
        members.reverse(true)

        then:
        verifyAll {
            admitted.names().names()*.text() == ["Second.TXT", "First.TXT"]
            admitted.names().names()*.comparisonKey() == ["second.txt", "first.txt"]
            admitted.members() == originalMembers
            admitted.memberCount() == 2
            overLimit.memberCount() == Integer.MAX_VALUE
            overLimit.members().isEmpty()
        }
    }

    def "requires the request builder's #field field"() {
        given:
        def input = source("x")
        def values = [
            names: batch(["entry.txt"]),
            members: [new ZipMember(1, input)],
            limits: limits(1, 1),
            protection: new ZipProtection.None(),
            cancelled: RUNNING
        ]
        def builder = ZipRequest.builder()
        values.remove(field)
        values.each { name, value -> builder."$name"(value) }

        when:
        builder.build()

        then:
        def failure = thrown(NullPointerException)
        verifyAll {
            failure.message == field
            input.attempts == 0
            input.closes == 0
        }

        where:
        field << ["names", "members", "limits", "protection", "cancelled"]
    }

}
