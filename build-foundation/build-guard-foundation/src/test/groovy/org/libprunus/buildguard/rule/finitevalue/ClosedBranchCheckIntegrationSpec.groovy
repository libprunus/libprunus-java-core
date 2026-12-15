package org.libprunus.buildguard.rule.finitevalue

import static org.libprunus.buildguard.rule.surface.fixture.GuardSettlement.findings

import org.libprunus.buildguard.javasource.NativeEnumCases
import org.libprunus.buildguard.rule.RuleResult
import org.libprunus.buildguard.source.CompilerFacts
import org.libprunus.buildguard.source.SourcePosition
import org.libprunus.buildguard.table.ProjectTables
import spock.lang.Specification

class ClosedBranchCheckIntegrationSpec extends Specification {
    private static final String TYPE = 'sample.Selection'
    private static final Set<String> BRANCHES = Set.of('NORTH', 'SOUTH')
    private static final SourcePosition SWITCH = new SourcePosition('src/sample/Selection.groovy', OptionalInt.of(11), OptionalInt.of(5))

    private enum InputChange {
        NONE,
        ABSORBING_DEFAULT,
        OMITTED_GROOVY_BRANCH
    }

    def 'settlement requires an exhaustive Groovy dispatch without a default for every declared branch'() {
        given:
        def javaType = new CompilerFacts.ClosedType(TYPE, BRANCHES)
        def handled = change == InputChange.OMITTED_GROOVY_BRANCH ? Set.of('NORTH') : BRANCHES
        def dispatch = new CompilerFacts.Dispatch(javaType, handled, change == InputChange.ABSORBING_DEFAULT, SWITCH)
        def java = new CompilerFacts([], [])
        def groovy = new CompilerFacts([], [dispatch])

        when:
        def result = settle(java, groovy)

        then:
        verifyAll {
            result.size() == (reason == null ? 0 : 1)
            result*.occurrenceKind()*.value() == (reason == null ? [] : [reason])
            result*.symbol()*.canonicalKey() == (reason == null ? [] : [TYPE])
            result*.position() == (reason == null ? [] : [Optional.ofNullable(position)])
        }

        where:
        change                             || reason                    | position
        InputChange.NONE                   || null                      | null
        InputChange.ABSORBING_DEFAULT      || 'absorbing-default'        | SWITCH
        InputChange.OMITTED_GROOVY_BRANCH  || 'missing-groovy-branches'  | SWITCH
    }

    private static List settle(CompilerFacts java, CompilerFacts groovy) {
        def facts = [(CompilerFacts.JAVA): java, (CompilerFacts.GROOVY): groovy]
        def upstream = [(NativeEnumCases.ID): new RuleResult(NativeEnumCases.ID, [])]
        def unusedTables = [require: { role, type -> throw new AssertionError('The rule consumes projected facts') }] as ProjectTables
        findings(ClosedBranchCheck.ID, facts, unusedTables, upstream)
    }
}
