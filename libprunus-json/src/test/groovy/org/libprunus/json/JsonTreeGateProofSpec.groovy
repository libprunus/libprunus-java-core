package org.libprunus.json

import static org.libprunus.json.fixture.JsonTreeGateFixture.DEPTH_BOUND
import static org.libprunus.json.fixture.JsonTreeGateFixture.ROOMY_LENGTH
import static org.libprunus.json.fixture.JsonTreeGateFixture.arrayOf
import static org.libprunus.json.fixture.JsonTreeGateFixture.limits
import static org.libprunus.json.fixture.JsonTreeGateFixture.nestedArrays
import static org.libprunus.json.fixture.JsonTreeGateFixture.number
import static org.libprunus.json.fixture.JsonTreeGateFixture.objectOf
import static org.libprunus.json.fixture.JsonTreeGateFixture.text
import static org.libprunus.json.fixture.JsonTreeGateFixture.zeros

import spock.lang.Specification

class JsonTreeGateProofSpec extends Specification {

    static final int SHARED_SUBTREE_DEPTH = DEPTH_BOUND - 1

    def "an accepted check issues a proof bound to the checked root and a rejected check issues none"() {
        given:
        def validRoot = objectOf('a', arrayOf(number('1')))
        def invalidRoot = objectOf('a', number('1'), 'a', number('2'))

        when:
        def accepted = JsonTreeGate.check(validRoot, limits(ROOMY_LENGTH), [])
        def rejected = JsonTreeGate.check(invalidRoot, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            accepted instanceof JsonTreeResult.Accepted
            accepted.proof().root().is(validRoot)
            rejected instanceof JsonTreeResult.Rejected
            !(rejected instanceof JsonTreeResult.Accepted)
        }
    }

    def "a proof for a subtree is accepted in a new root and the new root gets its own proof"() {
        given:
        def subtree = objectOf('k', arrayOf(number('1'), text('v')))
        def subtreeProof = JsonTreeGate.check(subtree, limits(ROOMY_LENGTH), []).proof()
        def newRoot = arrayOf(subtree, subtree)

        when:
        def result = JsonTreeGate.check(newRoot, limits(ROOMY_LENGTH), [subtreeProof])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            result.proof().root().is(newRoot)
            !result.proof().root().is(subtree)
            subtreeProof.root().is(subtree)
        }
    }

    def "a proof for the same root is accepted again by a fresh check of that root"() {
        given:
        def root = objectOf('k', number('1'))
        def proof = JsonTreeGate.check(root, limits(ROOMY_LENGTH), []).proof()

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [proof])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            result.proof().root().is(root)
        }
    }

    def "a proof for a scalar root can be reused inside a new array"() {
        given:
        def scalar = text('shared')
        def proof = JsonTreeGate.check(scalar, limits(ROOMY_LENGTH), []).proof()
        def newRoot = arrayOf(scalar, scalar)

        when:
        def result = JsonTreeGate.check(newRoot, limits(ROOMY_LENGTH), [proof])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            result.proof().root().is(newRoot)
        }
    }

    def "reusing a proof still counts the subtree once per occurrence against the length bound"() {
        given:
        def subtree = arrayOf(number('1'), number('2'))
        def proof = JsonTreeGate.check(subtree, limits(ROOMY_LENGTH), []).proof()
        def newRoot = arrayOf(subtree, subtree, subtree)

        when:
        def exact = JsonTreeGate.check(newRoot, limits(19), [proof])
        def oneShort = JsonTreeGate.check(newRoot, limits(18), [proof])

        then:
        verifyAll {
            exact instanceof JsonTreeResult.Accepted
            oneShort instanceof JsonTreeResult.Rejected
            !(oneShort instanceof JsonTreeResult.Accepted)
            oneShort.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            oneShort.position().slots().isEmpty()
        }
    }

    def "reusing a proof still checks the length of a proven subtree under a smaller bound at the new root"() {
        given:
        def subtree = arrayOf(number('1'), number('2'))
        def proof = JsonTreeGate.check(subtree, limits(ROOMY_LENGTH), []).proof()

        when:
        def sameBound = JsonTreeGate.check(subtree, limits(5), [proof])
        def smallerBound = JsonTreeGate.check(subtree, limits(4), [proof])

        then:
        verifyAll {
            sameBound instanceof JsonTreeResult.Accepted
            smallerBound instanceof JsonTreeResult.Rejected
            smallerBound.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            smallerBound.position().slots().isEmpty()
        }
    }

    def "reusing a proof still checks the depth of a proven chain once the new root nests it deeper"() {
        given:
        def chain = nestedArrays(SHARED_SUBTREE_DEPTH)
        def proof = JsonTreeGate.check(chain, limits(ROOMY_LENGTH, DEPTH_BOUND), []).proof()
        def atBound = arrayOf(chain)
        def pastBound = arrayOf(arrayOf(chain))

        when:
        def accepted = JsonTreeGate.check(atBound, limits(ROOMY_LENGTH, DEPTH_BOUND), [proof])
        def rejected = JsonTreeGate.check(pastBound, limits(ROOMY_LENGTH, DEPTH_BOUND), [proof])

        then:
        verifyAll {
            accepted instanceof JsonTreeResult.Accepted
            rejected instanceof JsonTreeResult.Rejected
            !(rejected instanceof JsonTreeResult.Accepted)
            rejected.kind() == JsonTreeResult.Kind.NESTING_DEPTH
            rejected.position().slots() == zeros(DEPTH_BOUND)
        }
    }

    def "reusing a proof still checks the depth of the proven root under a shallower bound"() {
        given:
        def chain = nestedArrays(SHARED_SUBTREE_DEPTH)
        def proof = JsonTreeGate.check(chain, limits(ROOMY_LENGTH, DEPTH_BOUND), []).proof()

        when:
        def result = JsonTreeGate.check(chain, limits(ROOMY_LENGTH, SHARED_SUBTREE_DEPTH - 1), [proof])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            result.kind() == JsonTreeResult.Kind.NESTING_DEPTH
            result.position().slots() == zeros(SHARED_SUBTREE_DEPTH - 1)
        }
    }

    def "a proof for one subtree does not excuse a different faulty sibling subtree"() {
        given:
        def proven = objectOf('a', number('1'))
        def proof = JsonTreeGate.check(proven, limits(ROOMY_LENGTH), []).proof()
        def faulty = objectOf('b', number('1'), 'b', number('2'))
        def newRoot = arrayOf(proven, faulty)

        when:
        def result = JsonTreeGate.check(newRoot, limits(ROOMY_LENGTH), [proof])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [1, 1]
        }
    }

    def "a proof for a subtree does not excuse a duplicate member name in the new root object that holds it"() {
        given:
        def proven = objectOf('inner', number('1'))
        def proof = JsonTreeGate.check(proven, limits(ROOMY_LENGTH), []).proof()
        def newRoot = objectOf('a', proven, 'a', proven)

        when:
        def result = JsonTreeGate.check(newRoot, limits(ROOMY_LENGTH), [proof])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [1]
        }
    }

    def "a proven subtree placed twice in separate scopes keeps each occurrence's own member names"() {
        given:
        def proven = objectOf('s', number('1'))
        def proof = JsonTreeGate.check(proven, limits(ROOMY_LENGTH), []).proof()
        def newRoot = objectOf('s', proven, 't', proven)

        when:
        def result = JsonTreeGate.check(newRoot, limits(ROOMY_LENGTH), [proof])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            !(result instanceof JsonTreeResult.Rejected)
        }
    }

    def "a proof for an unrelated tree and an empty proof list give the same answers for the same root"() {
        given:
        def unrelated = arrayOf(number('9'))
        def unrelatedProof = JsonTreeGate.check(unrelated, limits(ROOMY_LENGTH), []).proof()
        def root = objectOf('a', number('1'), 'a', number('2'))

        when:
        def withProof = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [unrelatedProof])
        def withoutProof = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            withProof instanceof JsonTreeResult.Rejected
            withoutProof instanceof JsonTreeResult.Rejected
            withProof.kind() == withoutProof.kind()
            withProof.position().slots() == withoutProof.position().slots()
        }
    }

    def "several proofs for different subtrees can be reused in one new root"() {
        given:
        def first = objectOf('f', number('1'))
        def second = arrayOf(text('s'))
        def proofs = [first, second].collect { JsonTreeGate.check(it, limits(ROOMY_LENGTH), []).proof() }
        def newRoot = arrayOf(first, second, first)

        when:
        def result = JsonTreeGate.check(newRoot, limits(ROOMY_LENGTH), proofs)

        then:
        verifyAll {
            proofs.size() == 2
            result instanceof JsonTreeResult.Accepted
            result.proof().root().is(newRoot)
        }
    }
}
