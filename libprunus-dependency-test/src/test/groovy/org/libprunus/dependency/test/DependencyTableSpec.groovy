package org.libprunus.dependency.test

import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

class DependencyTableSpec extends Specification {

    static final String ONE = ':sample/main/sample.one'
    static final String TWO = ':sample/main/sample.two'
    static final String THREE = ':sample/main/sample.three'

    @TempDir
    Path directory

    def "a valid table reads into its units in file order with their ordered targets"() {
        given:
        def file = write(document(1, [
                unitRow(ONE, [THREE, TWO]),
                unitRow(THREE, [TWO]),
                unitRow(TWO, []),
        ]))

        when:
        def rows = DependencyTable.read(file)

        then:
        verifyAll {
            rows.size() == 3
            rows.collect { unit, targets -> unit.toString() } == [ONE, THREE, TWO]
            rows.collect { unit, targets -> targets*.toString() } == [[THREE, TWO], [TWO], []]
        }
    }

    def "an invalid table is refused with the table location and the problem"() {
        given:
        def file = write(json)

        when:
        DependencyTable.read(file)

        then:
        def refusal = thrown(AssertionError)
        verifyAll {
            refusal.message.startsWith('config/build-guards/dependencies.json: ')
            refusal.message.contains(problem)
        }

        where:
        json                                                                   || problem
        document(2, [unitRow(ONE, [])])                                        || 'schemaVersion must be 1'
        document(1, [unitRow(TWO, []), unitRow(ONE, [])])                      || "units must be sorted and unique at ${ONE}"
        document(1, [unitRow(ONE, []), unitRow(ONE, [])])                      || "units must be sorted and unique at ${ONE}"
        document(1, [unitRow(ONE, [TWO, THREE]), unitRow(THREE, []),
                     unitRow(TWO, [])])                                        || "dependsOn must be sorted and unique at ${THREE}"
        document(1, [unitRow(ONE, [TWO, TWO]), unitRow(TWO, [])])              || "dependsOn must be sorted and unique at ${TWO}"
        document(1, [unitRow(ONE, [TWO])])                                     || "${ONE} -> ${TWO} has no listed target unit"
        document(1, [unitRow('not-a-unit', [])])                               || 'invalid unit not-a-unit'
    }

    def "a unit identifier splits into project path, source set and package and prints back unchanged"() {
        when:
        def unit = DependencyTable.Unit.parse(identifier)

        then:
        verifyAll {
            unit.projectPath() == projectPath
            unit.sourceSet() == sourceSet
            unit.packageName() == packageName
            unit.toString() == identifier
        }

        where:
        identifier                      || projectPath     | sourceSet | packageName
        ':sample/main/sample.one'       || ':sample'       | 'main'    | 'sample.one'
        ':sample/main/sample.one/extra' || ':sample'       | 'main'    | 'sample.one/extra'
        ':group:sample/test/a.b.c'      || ':group:sample' | 'test'    | 'a.b.c'
    }

    def "a malformed unit identifier is refused"() {
        when:
        DependencyTable.Unit.parse(identifier)

        then:
        def refusal = thrown(AssertionError)
        refusal.message.endsWith("invalid unit ${identifier}")

        where:
        identifier << ['sample/main/sample.one', ':sample/main', ':sample//sample.one', ':sample/main/ ']
    }

    private Path write(String content) {
        Files.writeString(directory.resolve('dependencies.json'), content)
    }

    private static String document(Object schemaVersion, List<String> rows) {
        "{\"schemaVersion\":${schemaVersion},\"units\":[${rows.join(',')}]}".toString()
    }

    private static String unitRow(String unit, List<String> targets) {
        "{\"unit\":\"${unit}\",\"dependsOn\":[${targets.collect { "\"${it}\"" }.join(',')}]}".toString()
    }
}
