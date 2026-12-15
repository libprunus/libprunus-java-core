package org.libprunus.document.archive

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.document.archive.fixture.NamingFixtures.*

import spock.lang.Specification

class ArchiveNamesAlgorithmSpec extends Specification {
    private static final String SUFFIX_LEAVING_ONE_STEM_BYTE = "." + "s" * 253
    private static final List<String> OCCUPIED_NUMBERED_PREFIXES =
            ["x" * 251] + (2..9).collect { ("x" * 247) + " (${it})".toString() }

    def "chooses the first safe unused export segment without cutting suffixes or code points"() {
        given:
        def inputs = occupied.collect { exportName(it, ".txt") } + exportName(stem, suffix)
        ArchiveNameComparison comparison = { String name -> Optional.of(name.toLowerCase(Locale.ROOT)) }

        when:
        def outcome = ArchiveNames.export(inputs, comparison, budget())
        def repeated = ArchiveNames.export(inputs, comparison, budget())

        then:
        verifyAll {
            texts(outcome) == occupied.collect { it + ".txt" } + [expected]
            texts(repeated) == texts(outcome)
            texts(outcome).last().endsWith(suffix)
            texts(outcome).last().getBytes(UTF_8).length <= ArchiveNames.MAXIMUM_SEGMENT_UTF8_BYTES
        }

        where:
        stem                  | suffix | occupied                     || expected
        "a/b\\c\td"          | ".txt" | []                           || "a_b_c_d.txt"
        "x" * 252             | ".gz"  | []                           || "x" * 252 + ".gz"
        "x" * 247 + "😀yz"    | ".txt" | []                           || "x" * 247 + "😀.txt"
        "x" * 248 + "😀"      | ".txt" | []                           || "x" * 248 + ".txt"
        "file"                | ".txt" | ["FILE", "file (2)", "file (4)"] || "file (3).txt"
        "file"                | ".txt" | ["file", "file (3)"]           || "file (2).txt"
        "x" * 251 + "q"       | ".txt" | OCCUPIED_NUMBERED_PREFIXES   || "x" * 246 + " (10).txt"
    }

    def "refuses export stems or suffixes that cannot form a valid segment"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }

        when:
        def names = [exportName(stem, suffix)]
        def outcome = ArchiveNames.export(names, comparison, budget())
        def repeated = ArchiveNames.export(names, comparison, budget())

        then:
        verifyAll {
            outcome == new ArchiveNaming.Refused(ZipRefusal.INVALID_NAME)
            repeated == outcome
            compared.isEmpty()
        }

        where:
        stem                      | suffix
        ""                        | ".txt"
        "."                       | ".txt"
        ".."                      | ".txt"
        "leaf"                    | ".bad/name"
        "leaf"                    | ".bad\\name"
        "leaf"                    | ".bad\nname"
        "leaf"                    | "." + "s" * 254
        ".a\uD800" + "a" * 256   | ".txt"
    }

    def "refuses the malformed registered export suffix #label before comparison"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }

        when:
        def outcome = ArchiveNames.export([exportName("leaf", suffix)], comparison, budget())

        then:
        verifyAll {
            outcome == new ArchiveNaming.Refused(ZipRefusal.INVALID_NAME)
            compared.isEmpty()
        }

        where:
        label                  | suffix
        "dot only"             | "."
        "missing leading dot"  | "txt"
        "255 UTF-8 bytes"      | "." + "é" * 127
    }

    def "refuses an unnumbered candidate when the suffix leaves no room for the first stem code point"() {
        given:
        def suffix = SUFFIX_LEAVING_ONE_STEM_BYTE
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }

        when:
        def outcome = ArchiveNames.export([exportName("é", suffix)], comparison, budget())

        then:
        verifyAll {
            outcome == new ArchiveNaming.Refused(ZipRefusal.INVALID_NAME)
            compared.isEmpty()
        }
    }

    def "refuses a numbered candidate as invalid when no stem prefix fits"() {
        given:
        def suffix = SUFFIX_LEAVING_ONE_STEM_BYTE
        def name = exportName("a", suffix)
        List<String> compared = []
        ArchiveNameComparison comparison = { String candidate -> compared << candidate; Optional.of(candidate) }

        when:
        def outcome = ArchiveNames.export([name, name], comparison, budget())

        then:
        verifyAll {
            outcome == new ArchiveNaming.Refused(ZipRefusal.INVALID_NAME)
            compared.toSet() == [name.stem() + suffix].toSet()
        }
    }

    def "numbers a duplicate whose stem exactly fills the segment with the longest fitting suffix"() {
        given:
        def stem = "x" * ArchiveNames.MAXIMUM_SEGMENT_UTF8_BYTES
        def suffix = ".t"
        def names = [exportName(stem, suffix), exportName(stem, suffix)]

        when:
        def outcome = ArchiveNames.export(names, EXACT, budget())

        then:
        verifyAll {
            texts(outcome) == ["x" * 253 + suffix, "x" * 249 + " (2)" + suffix]
            texts(outcome).every { it.getBytes(UTF_8).length <= ArchiveNames.MAXIMUM_SEGMENT_UTF8_BYTES }
        }
    }

    def "refuses as work limited when the candidate budget runs out while numbering is still possible"() {
        given:
        def names = [exportName("file"), exportName("file")]

        when:
        def outcome = ArchiveNames.export(names, EXACT, budget(20, 2))

        then:
        outcome == new ArchiveNaming.Refused(ZipRefusal.NAME_WORK_LIMIT)
    }

    def "keeps the fitting export stem prefix when a lone surrogate lies beyond it"() {
        given:
        def suffix = ".txt"
        def stem = "a" * ArchiveNames.MAXIMUM_SEGMENT_UTF8_BYTES + "\uD800"
        def keptPrefix = "a" * (ArchiveNames.MAXIMUM_SEGMENT_UTF8_BYTES - suffix.length())

        when:
        def outcome = ArchiveNames.export([exportName(stem, suffix)], EXACT, budget())

        then:
        outcome instanceof ArchiveNaming.Named
        outcome.batch().names()*.text() == [keptPrefix + suffix]
    }
}
