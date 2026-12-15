package org.libprunus.document.archive

import static org.libprunus.document.archive.ZipRefusal.*
import static org.libprunus.document.archive.fixture.NamingFixtures.*

import java.util.function.BooleanSupplier
import spock.lang.Specification

class ArchiveNamesSpec extends Specification {
    def "validates ordinary final segments and assigns unique export names in input order"() {
        when:
        def ordinary = ArchiveNames.regular(["incoming/item.txt", "selected/item.txt"], EXACT, budget())
        def exported = ArchiveNames.export(["a_b (2)", "a/b", "a_b"].collect { exportName(it) }, EXACT, budget())

        then:
        ordinary == new ArchiveNaming.Refused(DUPLICATE_NAME)
        texts(exported) == ["a_b (2).txt", "a_b.txt", "a_b (3).txt"]
        exported.batch().names()*.comparisonKey() == ["a_b (2).txt", "a_b.txt", "a_b (3).txt"]
    }

    def "compares only the safe final UTF-8 segment of each regular name"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }

        when:
        def result = ArchiveNames.regular(["first.txt", candidate], comparison, budget())

        then:
        verifyAll {
            texts(result) == ["first.txt", display]
            compared == ["first.txt", display]
        }

        where:
        candidate            || display
        "folder/file.txt"    || "file.txt"
        "é" * 127            || "é" * 127
        "é" * 127 + "x"      || "é" * 127 + "x"
        "a" * 251 + "😀"     || "a" * 251 + "😀"
    }

    def "refuses the entire regular batch before comparing an unsafe final segment"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }

        when:
        def result = ArchiveNames.regular(["first.txt", candidate], comparison, budget())

        then:
        verifyAll {
            result == new ArchiveNaming.Refused(INVALID_NAME)
            compared == ["first.txt"]
        }

        where:
        candidate << [".", "folder/..", "folder/", "", "folder/C:relative.txt", "folder/C:\\absolute.txt",
            "folder/a\\b.txt", "folder/line\nbreak", "folder/\uD800", "folder/\uDC00", "é" * 128, "a" * 252 + "😀"]
    }

    def "refuses an over-long regular segment before calling the comparison"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }

        when:
        def result = ArchiveNames.regular(["a" * 256], comparison, budget())

        then:
        verifyAll {
            result == new ArchiveNaming.Refused(INVALID_NAME)
            compared.isEmpty()
        }
    }

    def "refuses a Windows-incompatible regular segment #label before comparison"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }

        when:
        def result = ArchiveNames.regular(["incoming/" + segment], comparison, budget())

        then:
        verifyAll {
            result == new ArchiveNaming.Refused(INVALID_NAME)
            compared.isEmpty()
        }

        where:
        [label, segment] << windowsExportNames().collect { label, stem, suffix -> [label, stem + suffix] } +
                [["bare device", "NUL"], ["terminal dot", "leaf."], ["terminal space", "leaf "]]
    }

    def "refuses a Windows-incompatible export name #label before comparison"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }

        when:
        def result = ArchiveNames.export([exportName(stem, suffix)], comparison, budget())

        then:
        verifyAll {
            result == new ArchiveNaming.Refused(INVALID_NAME)
            compared.isEmpty()
        }

        where:
        [label, stem, suffix] << windowsExportNames()
    }

    def "claims the unnumbered name for the earliest member and numbers later collisions in input order"() {
        given:
        ArchiveNameComparison folded = { String name -> Optional.of(name.toLowerCase(Locale.ROOT)) }
        def inputs = stems.collect { exportName(it) }

        when:
        def result = ArchiveNames.export(inputs, folded, budget())

        then:
        texts(result) == expected
        def keys = result.batch().names()*.comparisonKey()
        keys == expected.collect { it.toLowerCase(Locale.ROOT) }
        keys.toSet().size() == stems.size()

        where:
        stems                                     || expected
        ["a/b", "a_b"]                            || ["a_b.txt", "a_b (2).txt"]
        ["a_b", "a/b"]                            || ["a_b.txt", "a_b (2).txt"]
        ["A_B", "a_b (2)", "a/b"]                   || ["A_B.txt", "a_b (2).txt", "a_b (3).txt"]
        ["x" * 251 + "a", "X" * 251 + "b"]        || ["x" * 251 + ".txt", "X" * 247 + " (2).txt"]
    }

    def "refuses export naming when its member count or comparison facts are inadmissible"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name ->
            compared << name
            Optional.ofNullable(keys[name])
        }
        def inputs = stems.collect { exportName(it) }

        when:
        def result = ArchiveNames.export(inputs, comparison, budget(maximumMembers, maximumCandidates))

        then:
        verifyAll {
            result == new ArchiveNaming.Refused(reason)
            compared.toSet() == expectedCandidates.toSet()
        }

        where:
        stems           | maximumMembers | maximumCandidates | keys                                           || reason                     | expectedCandidates
        ["a", "a"]      | 1            | 0                 | [:]                                            || MEMBER_LIMIT               | []
        ["a"]           | 1            | 1                 | [:]                                            || NAME_COMPARISON_UNPROVABLE | ["a.txt"]
        ["a", "a", "a"] | 3            | 6                 | ["a.txt": "a", "a (2).txt": "b", "a (3).txt": "b"]   || NAME_COMPARISON_UNPROVABLE | ["a.txt", "a (2).txt", "a (3).txt"]
        ["a", "a"]      | 2            | 2                 | ["a.txt": "a", "a (2).txt": "b"]                  || NAME_WORK_LIMIT            | ["a.txt"]
    }

    def "cancels export naming without comparing another candidate after #comparedCount comparisons"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }
        BooleanSupplier cancelled = { compared.size() >= comparedCount }
        def inputs = stems.collect { exportName(it) }

        when:
        def result = ArchiveNames.export(inputs, comparison, budget(stems.size(), maximumCandidates, cancelled))

        then:
        verifyAll {
            result == new ArchiveNaming.Cancelled()
            compared == expectedCandidates
        }

        where:
        stems      | maximumCandidates | comparedCount || expectedCandidates
        ["a"]      | 1                 | 0             || []
        ["a", "b"] | 2                 | 1             || ["a.txt"]
        ["a"]      | 1                 | 1             || ["a.txt"]
        ["a", "a"] | 3                 | 2             || ["a.txt", "a.txt"]
    }

    def "uses the last reserved member candidate and a separate allowance for the outer ZIP name"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }
        def inputs = stems.collect { exportName(it) }

        when:
        def members = ArchiveNames.export(inputs, comparison, budget(stems.size(), maximumCandidates))
        def outer = ArchiveNames.export([exportName("run/one", ".zip")], comparison, budget(1, 1))

        then:
        verifyAll {
            texts(members) == expectedNames
            texts(outer) == ["run_one.zip"]
            compared == expectedCandidates
        }

        where:
        stems             | maximumCandidates || expectedNames                  | expectedCandidates
        ["a", "a"]        | 3                 || ["a.txt", "a (2).txt"]           | ["a.txt", "a.txt", "a (2).txt", "run_one.zip"]
        ["a (2)", "a", "a"] | 5                 || ["a (2).txt", "a.txt", "a (3).txt"] | ["a (2).txt", "a.txt", "a.txt", "a (2).txt", "a (3).txt", "run_one.zip"]
    }

    def "refuses before comparing an unbudgeted numbered successor"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }
        def inputs = ["a (2)", "a", "a"].collect { exportName(it) }

        when:
        def result = ArchiveNames.export(inputs, comparison, budget(3, 4))

        then:
        verifyAll {
            result == new ArchiveNaming.Refused(NAME_WORK_LIMIT)
            compared == ["a (2).txt", "a.txt", "a.txt", "a (2).txt"]
        }
    }

    def "requires a stop supplier when constructing a naming budget"() {
        when:
        new ArchiveNames.Budget(0, 0L, null)

        then:
        def failure = thrown(NullPointerException)
        failure.message == "cancelled"
    }

    def "requires a nonnegative name limit before any comparisons"() {
        when:
        budget(-1, 1)

        then:
        thrown(IllegalArgumentException)
    }

    private static List<List<String>> windowsExportNames() {
        [
            ["CON with an extension and mixed case", "cOn", ".txt"],
            ["PRN with an extension", "PRN", ".bin"],
            ["AUX with an extension", "aux", ".csv"],
            ["NUL with an extension", "NUL", ".md"],
            ["COM1 with an extension", "COM1", ".txt"],
            ["COM9 with an extension", "com9", ".txt"],
            ["LPT1 with an extension", "lpt1", ".txt"],
            ["LPT9 with an extension", "LPT9", ".txt"],
            ["device before multiple extensions", "CON.backup", ".txt"],
            ["space before a device extension", "NUL ", ".txt"],
            ["dot before an extension", "leaf.", ".txt"],
            ["space before an extension", "leaf ", ".txt"],
            ["colon within the stem", "leaf:copy", ".txt"],
            ["colon within the extension", "leaf", ".tx:t"]
        ] + [["COM", "LPT"], ["¹", "²", "³"]].combinations().collect { device, digit ->
            ["superscript device " + device + digit, device + digit, ".txt"]
        }
    }

}
