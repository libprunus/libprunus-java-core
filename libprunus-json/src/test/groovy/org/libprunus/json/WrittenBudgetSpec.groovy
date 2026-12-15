package org.libprunus.json

import spock.lang.Specification

class WrittenBudgetSpec extends Specification {

    def "a limit of zero is accepted and has nothing remaining"() {
        when:
        def budget = new WrittenBudget(0L)

        then:
        verifyAll {
            budget.remaining() == 0L
            budget.permits(0L)
            !budget.permits(1L)
        }
    }

    def "remaining reports the limit before anything is taken"() {
        expect:
        new WrittenBudget(7L).remaining() == 7L
    }

    def "permits is true up to the remaining amount and false one past it, without consuming"() {
        given:
        def budget = new WrittenBudget(5L)

        expect:
        verifyAll {
            budget.permits(5L)
            !budget.permits(6L)
            budget.remaining() == 5L
        }
    }

    def "taking within the budget deducts it and taking exactly the rest empties it"() {
        given:
        def budget = new WrittenBudget(5L)

        when:
        def first = budget.take(2L)
        def second = budget.take(3L)

        then:
        verifyAll {
            first
            second
            budget.remaining() == 0L
        }
    }

    def "taking more than remains is refused and leaves the budget unchanged"() {
        given:
        def budget = new WrittenBudget(5L)

        when:
        def taken = budget.take(6L)

        then:
        verifyAll {
            !taken
            budget.remaining() == 5L
        }
    }
}
