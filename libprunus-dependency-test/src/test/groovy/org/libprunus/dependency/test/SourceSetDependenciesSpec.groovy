package org.libprunus.dependency.test

import java.nio.file.Path
import org.libprunus.dependency.test.DependencyTable.Unit
import org.libprunus.dependency.test.fixture.ClassSetFixture
import spock.lang.Specification
import spock.lang.TempDir

class SourceSetDependenciesSpec extends Specification {

    static final String FIRST = ':sample/main/sample.first'
    static final String SECOND = ':sample/main/sample.second'
    static final String THIRD = ':sample/main/sample.third'

    @TempDir
    Path directory

    def context = new SourceSetDependencies.Context(':sample', 'main')

    def "a class set matching its declared units and edges produces no failure"() {
        given:
        def classes = ClassSetFixture.importClasses(directory, [
                'sample.first.Origin' : ['sample.second.Target'],
                'sample.second.Target': [],
        ])
        def failures = []

        when:
        SourceSetDependencies.check(context, declared([(FIRST): [SECOND], (SECOND): []]), classes, failures)

        then:
        failures.isEmpty()
    }

    def "a reference to an undeclared unit fails naming both units and the referring class"() {
        given:
        def classes = ClassSetFixture.importClasses(directory, [
                'sample.first.Origin' : ['sample.second.Target'],
                'sample.second.Target': [],
        ])
        def failures = []

        when:
        SourceSetDependencies.check(context, declared([(FIRST): [], (SECOND): []]), classes, failures)

        then:
        verifyAll {
            failures.size() == 1
            failures[0] == "Undeclared edge ${FIRST} -> ${SECOND} (referring class sample.first.Origin)".toString()
        }
    }

    def "a reference through an array type counts as a reference to its element class"() {
        given:
        def classes = ClassSetFixture.importClasses(directory, [
                'sample.first.Origin' : ['sample.second.Target[]'],
                'sample.second.Target': [],
        ])
        def failures = []

        when:
        SourceSetDependencies.check(context, declared([(FIRST): [], (SECOND): []]), classes, failures)

        then:
        verifyAll {
            failures.size() == 1
            failures[0] == "Undeclared edge ${FIRST} -> ${SECOND} (referring class sample.first.Origin)".toString()
        }
    }

    def "references to JDK, third-party, other-module and same-package classes create no edge"() {
        given:
        def classes = ClassSetFixture.importClasses(directory, [
                'sample.first.Origin' : [
                        'java.util.List',
                        'com.tngtech.archunit.core.domain.JavaClass',
                        'org.libprunus.json.JsonToken',
                        'sample.first.Sibling',
                ],
                'sample.first.Sibling': [],
        ])
        def failures = []

        when:
        SourceSetDependencies.check(context, declared([(FIRST): []]), classes, failures)

        then:
        failures.isEmpty()
    }

    def "a declared edge no class refers to fails naming both units and the origin class"() {
        given:
        def classes = ClassSetFixture.importClasses(directory, [
                'sample.first.Origin' : [],
                'sample.second.Target': [],
        ])
        def failures = []

        when:
        SourceSetDependencies.check(context, declared([(FIRST): [SECOND], (SECOND): []]), classes, failures)

        then:
        verifyAll {
            failures.size() == 1
            failures[0] == "Unused edge ${FIRST} -> ${SECOND} (no referring class; origin class sample.first.Origin)".toString()
        }
    }

    def "a declared cycle fails listing each edge of the cycle with its referring class"() {
        given:
        def classes = ClassSetFixture.importClasses(directory, [
                'sample.first.Origin' : ['sample.second.Target'],
                'sample.second.Target': ['sample.first.Origin'],
        ])
        def failures = []

        when:
        SourceSetDependencies.check(context, declared([(FIRST): [SECOND], (SECOND): [FIRST]]), classes, failures)

        then:
        verifyAll {
            failures.size() == 3
            failures[0] == 'Declared cycle:'
            failures.tail() as Set == [
                    "  ${FIRST} -> ${SECOND} (referring class sample.first.Origin)".toString(),
                    "  ${SECOND} -> ${FIRST} (referring class sample.second.Target)".toString(),
            ] as Set
        }
    }

    def "a unit declared to depend on itself fails as a cycle"() {
        given:
        def classes = ClassSetFixture.importClasses(directory, ['sample.first.Origin': []])
        def failures = []

        when:
        SourceSetDependencies.check(context, declared([(FIRST): [FIRST]]), classes, failures)

        then:
        failures.findAll { it.startsWith('Declared cycle') } ==
                ["Declared cycle ${FIRST} -> ${FIRST} (referring class none)".toString()]
    }

    def "a package with classes but no declared unit fails naming the unit and one class"() {
        given:
        def classes = ClassSetFixture.importClasses(directory, [
                'sample.first.Origin': [],
                'sample.third.Stray' : [],
        ])
        def failures = []

        when:
        SourceSetDependencies.check(context, declared([(FIRST): []]), classes, failures)

        then:
        verifyAll {
            failures.size() == 1
            failures[0] == "Unlisted unit ${THIRD} (class sample.third.Stray)".toString()
        }
    }

    def "a listed isolated unit without compiled classes adds no failure"() {
        given:
        def classes = ClassSetFixture.importClasses(directory, ['sample.first.Origin': []])
        def failures = []

        when:
        SourceSetDependencies.check(context, declared([(FIRST): [], (SECOND): []]), classes, failures)

        then:
        failures.isEmpty()
    }

    def "a package name maps to its unit, and the default package to a named placeholder"() {
        expect:
        context.unitOf(packageName).toString() == unit

        where:
        packageName    || unit
        'sample.first' || FIRST
        ''             || ':sample/main/<default>'
    }

    private static Map<Unit, List<Unit>> declared(Map<String, List<String>> rows) {
        rows.collectEntries { String unit, List<String> targets -> [(Unit.parse(unit)): targets.collect { Unit.parse(it) }] }
    }
}
