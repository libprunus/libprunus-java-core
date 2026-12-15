package org.libprunus.core.log.runtime

import static org.libprunus.core.log.runtime.fixture.BudgetContextBuilder.contextWithBudget

import spock.lang.Specification

class ExactTypeRenderersAlgorithmSpec extends Specification {
    private static final int TIGHT_ARRAY_BUDGET = 4

    def "appendArrayTo renders empty brackets with either an unlimited budget or room for exactly two brackets"() {
        given:
        def builder = new StringBuilder()

        when:
        ExactTypeRenderers.appendArrayTo(contextWithBudget(builder, maxMessageLength), array)

        then:
        builder.toString() == "[]"

        where:
        [array, maxMessageLength] << [
            [
                [] as boolean[],
                [] as byte[],
                [] as char[],
                [] as short[],
                [] as int[],
                [] as long[],
                [] as float[],
                [] as double[],
            ],
            [-1, 2]
        ].combinations()
    }

    def "appendArrayTo routes failed primitive element appends through shared truncation marker for every primitive type"() {
        given:
        def builder = new StringBuilder()

        when:
        ExactTypeRenderers.appendArrayTo(contextWithBudget(builder, TIGHT_ARRAY_BUDGET), array)

        then:
        def rendered = builder.toString()
        rendered.startsWith("[")
        rendered.endsWith(StringBuilderWithContext.TRUNCATION_SUFFIX)
        rendered.length() <= TIGHT_ARRAY_BUDGET
        !rendered.contains(absentElementToken)

        where:
        [array, absentElementToken] << [
            [[true] as boolean[], "true"],
            [[Byte.MIN_VALUE] as byte[], "-128"],
            [['\uD83D' as char] as char[], "\\uD83D"],
            [[12345] as short[], "12345"],
            [[12345] as int[], "12345"],
            [[1234567890123456789L] as long[], "1234567890123456789"],
            [[1.25f] as float[], "1.25"],
            [[1.25d] as double[], "1.25"],
        ]
    }

    def "appendArrayTo renders the exact truncated text when the separator fits but the second element does not"() {
        given:
        def builder = new StringBuilder()

        when:
        ExactTypeRenderers.appendArrayTo(contextWithBudget(builder, budget), array)

        then:
        builder.toString() == expected

        where:
        budget | array                                         || expected
        10     | [true, false] as boolean[]                    || "[true, ..."
        8      | [(byte) 127, (byte) 64] as byte[]              || "[127,..."
        11     | ['\uD83D' as char, '\uDE00' as char] as char[] || "[\\uD83D,..."
        8      | [(short) 1234, (short) 5678] as short[]        || "[1234..."
        8      | [1234, 5678] as int[]                         || "[1234..."
        12     | [123456L, 789012L] as long[]                   || "[123456, ..."
        8      | [1.5f, 2.5f] as float[]                       || "[1.5,..."
        8      | [1.5d, 2.5d] as double[]                      || "[1.5,..."
    }

    def "appendArrayTo returns immediately when budget is exhausted before opening bracket"() {
        given:
        def builder = new StringBuilder()

        when:
        ExactTypeRenderers.appendArrayTo(contextWithBudget(builder, 0), array)

        then:
        builder.toString() == ""

        where:
        array << [
            [true] as boolean[],
            [(byte) 1] as byte[],
            ['a'] as char[],
            [(short) 1] as short[],
            [1] as int[],
            [1L] as long[],
            [1.5f] as float[],
            [1.5d] as double[],
        ]
    }

    def "appendArrayTo cuts into the first element via shared truncation marker when prependSeparator cannot fit ', ' between elements"() {
        given:
        def builder = new StringBuilder()
        def context = contextWithBudget(builder, 5)

        when:
        ExactTypeRenderers.appendArrayTo(context, [(byte) 123, (byte) 45] as byte[])

        then:
        builder.toString() == "[1..."
        context.isTruncated()
        !builder.toString().contains(", ")
        !builder.toString().contains("45")
        !builder.toString().contains("]")
    }

    def "appendArrayTo(char[]) renders consecutive surrogate elements as escaped tokens leaving no isolated surrogate char in the output"() {
        given: "a char array containing a surrogate pair laid out as two independent code units"
        def builder = new StringBuilder(256)
        char[] value = ['\uD83D' as char, '\uDE00' as char] as char[]

        when:
        ExactTypeRenderers.appendArrayTo(contextWithBudget(builder, -1), value)

        then:
        builder.toString() == "[\\uD83D, \\uDE00]"
        builder.toString().chars().noneMatch { cp -> Character.isSurrogate((char) cp) }
    }

    def "appendArrayTo(char[]) cuts before the surrogate escape when remaining budget cannot fit the 6-char form, leaving '[...' and suppressing the closing bracket"() {
        given: "a context with a budget that admits the opening bracket but cannot fit appendSurrogateEscape's 6-char form for the first element"
        def builder = new StringBuilder()
        def context = contextWithBudget(builder, 4)
        char[] value = ['\uD83D' as char] as char[]

        when:
        ExactTypeRenderers.appendArrayTo(context, value)

        then:
        builder.toString() == "[..."
        context.isTruncated()

        and:
        !builder.toString().contains("\\uD83D")
        !builder.toString().contains("]")
        builder.toString().chars().noneMatch { cp -> Character.isSurrogate((char) cp) }
    }

    def "appendArrayTo with unlimited budget renders all elements regardless of accumulated length"() {
        given:
        def builder = new StringBuilder()
        int[] array = (1..50) as int[]

        when:
        ExactTypeRenderers.appendArrayTo(contextWithBudget(builder, -1), array)

        then:
        builder.toString() == "[" + (1..50).join(", ") + "]"
    }

    def "appendArrayTo with unlimited budget preserves exact int and long array formatting for signed edge values"() {
        given:
        def builder = new StringBuilder()

        when:
        ExactTypeRenderers.appendArrayTo(contextWithBudget(builder, -1), array)

        then:
        builder.toString() == expected

        where:
        [array, expected] << [
            [[Integer.MIN_VALUE, -1, 0, Integer.MAX_VALUE] as int[], "[-2147483648, -1, 0, 2147483647]"],
            [[Long.MIN_VALUE, -1L, 0L, Long.MAX_VALUE] as long[], "[-9223372036854775808, -1, 0, 9223372036854775807]"],
        ]
    }
}
