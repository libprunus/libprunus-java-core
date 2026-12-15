package org.libprunus.core.log.runtime

import static org.libprunus.core.log.runtime.fixture.BudgetContextBuilder.contextWithBudget

import java.nio.CharBuffer
import spock.lang.Specification

class StringBuilderWithContextAlgorithmSpec extends Specification {
    private static final int ESCAPE_FILLED_BUDGET = 10

    def setupSpec() {
        LogRuntimeTestSupport.resetBinding()
        LogRuntime.initializeBinding(new AbstractLogConfig() {
            @Override int getMaxMessageLength() { return 512 }
            @Override boolean isWhitelisted(Class<?> type) { return false }
        })
    }

    def "appendObjectTo dispatches each exact primitive-array type to its dedicated renderer"() {
        expect:
        render { b -> appendObjectTo(b, array, -1, 0) } == expected

        where:
        array                      | expected
        [true, false] as boolean[] | "[true, false]"
        [1, 2] as byte[]           | "[1, 2]"
        ['a', 'b'] as char[]       | "[a, b]"
        [1, 2] as short[]          | "[1, 2]"
        [1, 2] as int[]            | "[1, 2]"
        [1L, 2L] as long[]         | "[1, 2]"
        [1.0f, 2.0f] as float[]    | "[1.0, 2.0]"
        [1.0d, 2.0d] as double[]   | "[1.0, 2.0]"
        [] as boolean[]            | "[]"
        [] as byte[]               | "[]"
        [] as char[]               | "[]"
        [] as short[]              | "[]"
        [] as int[]                | "[]"
        [] as long[]               | "[]"
        [] as float[]              | "[]"
        [] as double[]             | "[]"
    }

    def "appendObjectTo dispatches each boxed primitive type via exact map entry"() {
        expect:
        render { b -> appendObjectTo(b, value, -1, 0) } == expected

        where:
        value                          | expected
        Integer.valueOf(7)             | "7"
        Long.valueOf(100L)             | "100"
        Double.valueOf(3.14)           | "3.14"
        Float.valueOf(2.5f)            | "2.5"
        Short.valueOf(5 as short)      | "5"
        Byte.valueOf(3 as byte)        | "3"
        Boolean.TRUE                   | "true"
        Character.valueOf('Z' as char) | "Z"
    }

    def "appendText appends text within budget and truncates when budget is exceeded"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder("log: "))

        when:
        boolean result = appendTextWithBudget(context, text, objectStartLength, maxObjectLength)

        then:
        result == expectedResult
        context.builder.toString() == expectedContent

        where:
        text                   | objectStartLength | maxObjectLength | expectedResult | expectedContent
        ""                     | 5                 | 10              | true           | "log: "
        "normal"               | 5                 | -1              | true           | "log: normal"
        "normal"               | 5                 | 10              | true           | "log: normal"
        "normal"               | 5                 | 4               | false          | "log: n..."
        "test😀"     | 5                 | 4               | false          | "log: t..."
        "test😀"     | 5                 | 5               | false          | "log: te..."
        "12345"                | 0                 | 7               | false          | "log:..."
        "12345"                | 0                 | 6               | false          | "log..."
        "12345"                | 0                 | 8               | false          | "log: ..."
        "a😀bcd"     | 0                 | 10              | false          | "log: a..."
    }

    def "appendText normalizes null input to the 'null' literal via the project null guard"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder("log: "))
        context.setMaxMessageLength(15)
        String nullText = null

        when:
        boolean result = context.append(nullText)

        then:
        result
        context.builder.toString() == "log: null"
        !context.isTruncated()
    }

    def "appendCharSequence appends CharSequence within budget and truncates when budget is exceeded"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder("log: "))

        when:
        boolean result = appendTextWithBudget(context, value, objectStartLength, maxObjectLength)

        then:
        result == expectedResult
        context.builder.toString() == expectedContent

        where:
        value                                  | objectStartLength | maxObjectLength | expectedResult | expectedContent
        new StringBuilder()                    | 5                 | -1              | true           | "log: "
        new StringBuilder()                    | 5                 | 10              | true           | "log: "
        new StringBuilder("normal")            | 5                 | -1              | true           | "log: normal"
        new StringBuilder("normal")            | 5                 | 10              | true           | "log: normal"
        new StringBuilder("normal")            | 5                 | 4               | false          | "log: n..."
        new StringBuilder("test😀")  | 5                 | 4               | false          | "log: t..."
        CharBuffer.wrap("a😀bcd")    | 5                 | 5               | false          | "log: a..."
    }

    def "appendCharSequence normalizes null input to the 'null' literal via the project null guard"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder("log: "))
        context.setMaxMessageLength(15)
        CharSequence nullValue = null

        when:
        boolean result = context.append(nullValue)

        then:
        result
        context.builder.toString() == "log: null"
        !context.isTruncated()
    }

    def "appendWithBudget for boolean appends value respecting the budget boundary and latches truncated on every overflow row"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder("pre:"))

        when:
        boolean result = appendPrimitiveWithBudget(context, value, objectStartLength, maxObjectLength)

        then:
        result == expectedResult
        context.builder.toString() == expectedContent
        context.isTruncated() == !expectedResult

        where:
        value | objectStartLength | maxObjectLength | expectedResult | expectedContent
        true  | 4                 | -1              | true           | "pre:true"
        false | 4                 | -1              | true           | "pre:false"
        true  | 4                 | 10              | true           | "pre:true"
        false | 4                 | 5               | true           | "pre:false"
        true  | 4                 | 3               | false          | "pre:..."
        false | 4                 | 3               | false          | "pre:..."
        true  | 4                 | 0               | false          | "p..."
        false | 4                 | 0               | false          | "p..."
        true  | 4                 | 1               | false          | "pr..."
        false | 4                 | 1               | false          | "pr..."
        false | 4                 | 4               | false          | "pre:..."
        false | 4                 | 2               | false          | "pre..."
    }

    def "appendWithBudget for byte appends value respecting the budget boundary and latches truncated on every overflow row"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder())

        when:
        boolean result = appendPrimitiveWithBudget(context, (byte) value, 0, maxObjectLength)

        then:
        result == expectedResult
        context.builder.toString() == expectedContent
        context.isTruncated() == !expectedResult

        where:
        value          | maxObjectLength | expectedResult | expectedContent
        (byte) 0       | -1              | true           | "0"
        (byte) 0       | 1               | true           | "0"
        Byte.MAX_VALUE | -1              | true           | "127"
        Byte.MAX_VALUE | 3               | true           | "127"
        Byte.MIN_VALUE | -1              | true           | "-128"
        Byte.MIN_VALUE | 4               | true           | "-128"
        Byte.MIN_VALUE | 3               | false          | "..."
        Byte.MIN_VALUE | 2               | false          | ".."
        Byte.MIN_VALUE | 1               | false          | "."
        (byte) 42      | 0               | false          | ""
    }

    def "appendWithBudget for char appends value respecting the budget boundary"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder())

        when:
        boolean result = appendPrimitiveWithBudget(context, (char) value, 0, maxObjectLength)

        then:
        result == expectedResult
        context.builder.toString() == expectedContent

        where:
        value         | maxObjectLength | expectedResult | expectedContent
        (char) 'A'    | -1              | true           | "A"
        (char) 'A'    | 1               | true           | "A"
        (char) 'Z'    | 0               | false          | ""
        (char) '\u0000' | 1             | true           | "\u0000"
        (char) '\uFFFF' | 1             | true           | "\uFFFF"
        (char) '\uD83D' | -1            | true           | "\\uD83D"
        (char) '\uD83D' | 6             | true           | "\\uD83D"
        (char) '\uD83D' | 5             | false          | "..."
        (char) '\uDE00' | -1            | true           | "\\uDE00"
        (char) '\uD83D' | 3             | false          | "..."
        (char) '\uD83D' | 2             | false          | ".."
        (char) '\uD83D' | 1             | false          | "."
        (char) '\uD83D' | 4             | false          | "..."
        (char) '\uD83D' | 0             | false          | ""
        (char) 'A'    | 3              | true           | "A"
    }

    def "appendWithBudget for char produces correct \\uXXXX escape for representative high-surrogate and low-surrogate code points across the surrogate range"() {
        given: "a fresh context with unlimited budget so the escape path is exercised regardless of cut algorithm"
        def context = new StringBuilderWithContext(new StringBuilder())

        when:
        appendPrimitiveWithBudget(context, (char) codePoint, 0, -1)

        then:
        context.builder.toString() == String.format("\\u%04X", codePoint)

        where: "boundaries of the high- and low-surrogate ranges, with a representative emoji surrogate"
        codePoint << [0xD800, 0xD83D, 0xDBFF, 0xDC00, 0xDE00, 0xDFFF]
    }

    def "append(char) writes a 6-char surrogate escape when remaining budget equals exactly 6 and does not latch truncated"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder())
        context.setMaxMessageLength(6)

        when:
        boolean result = context.append((char) '\uD83D')

        then:
        result
        context.builder.toString() == "\\uD83D"
        context.builder.length() == 6
        !context.isTruncated()
    }

    def "append(char) writes an isolated high surrogate as a 6-char escape that exactly fills the budget"() {
        given:
        def builder = new StringBuilder("abcd")
        def context = new StringBuilderWithContext(builder)
        context.setMaxMessageLength(ESCAPE_FILLED_BUDGET)

        when:
        boolean accepted = context.append((char) '\uD83D')

        then:
        accepted
        builder.toString() == "abcd\\uD83D"
        builder.length() == ESCAPE_FILLED_BUDGET
    }

    def "an overflowing append after an escaped surrogate that fills the budget is refused, cuts the whole escape and ends with the ellipsis within the budget"() {
        given:
        def builder = new StringBuilder("abcd\\uD83D")
        def context = new StringBuilderWithContext(builder)
        context.setMaxMessageLength(ESCAPE_FILLED_BUDGET)

        when: "an additional append forces triggerTruncationBase, whose cut algorithm treats the escape as plain ASCII"
        boolean overflowAccepted = context.append("x")

        then:
        !overflowAccepted
        builder.length() <= ESCAPE_FILLED_BUDGET
        !builder.toString().endsWith("\\uD83D")
        builder.toString().endsWith("...")
        context.isTruncated()
    }

    def "appendWithBudget for short appends value respecting the budget boundary and latches truncated on every overflow row"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder())

        when:
        boolean result = appendPrimitiveWithBudget(context, (short) value, 0, maxObjectLength)

        then:
        result == expectedResult
        context.builder.toString() == expectedContent
        context.isTruncated() == !expectedResult

        where:
        value           | maxObjectLength | expectedResult | expectedContent
        (short) 0       | -1              | true           | "0"
        (short) 0       | 1               | true           | "0"
        Short.MAX_VALUE | -1              | true           | "32767"
        Short.MAX_VALUE | 5               | true           | "32767"
        Short.MIN_VALUE | -1              | true           | "-32768"
        Short.MIN_VALUE | 6               | true           | "-32768"
        Short.MIN_VALUE | 3               | false          | "..."
        Short.MIN_VALUE | 2               | false          | ".."
        Short.MIN_VALUE | 1               | false          | "."
        (short) 42      | 0               | false          | ""
    }

    def "appendWithBudget for numeric primitives honors logical maxMessageLength rather than StringBuilder physical capacity"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder(16))
        context.builder.append("a" * prefixLength)

        when:
        boolean result = appendPrimitiveWithBudget(context, value, prefixLength, budget)

        then:
        result
        context.builder.toString() == "a" * prefixLength + expectedAppended

        where:
        value              | prefixLength | budget | expectedAppended
        42                 | 13           | 20     | "42"
        9_876_543_210L     | 13           | 30     | "9876543210"
        1.5f               | 2            | 30     | "1.5"
        3.14159265358979d  | 0            | 50     | "3.14159265358979"
    }

    def "appendWithBudget for int returns correct result and final length across budget boundaries and latches truncated on every overflow row"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder())

        when:
        boolean result = appendPrimitiveWithBudget(context, value, 0, budget)

        then:
        result == expectedResult
        context.builder.length() == expectedLength
        context.isTruncated() == !expectedResult

        where:
        value             | budget | expectedResult | expectedLength
        0                 | 1      | true           | 1
        -1                | 2      | true           | 2
        100               | 3      | true           | 3
        1000              | 3      | false          | 3
        Integer.MAX_VALUE | 10     | true           | 10
        Integer.MIN_VALUE | 11     | true           | 11
        123456789         | 5      | false          | 3
        42                | 0      | false          | 0
    }

    def "appendWithBudget for long returns correct result and final length across budget boundaries and latches truncated on every overflow row"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder())

        when:
        boolean result = appendPrimitiveWithBudget(context, value, 0, budget)

        then:
        result == expectedResult
        context.builder.length() == expectedLength
        context.isTruncated() == !expectedResult

        where:
        value             | budget | expectedResult | expectedLength
        0L                | 1      | true           | 1
        999L              | 3      | true           | 3
        -99L              | 3      | true           | 3
        Long.MAX_VALUE    | 19     | true           | 19
        Long.MIN_VALUE    | 20     | true           | 20
        Long.MIN_VALUE    | 3      | false          | 3
        123456789L        | 5      | false          | 3
        42L               | 0      | false          | 0
    }

    def "appendWithBudget for float returns correct result across special and boundary values and latches truncated on every overflow row"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder())

        when:
        boolean result = appendPrimitiveWithBudget(context, value, 0, budget)

        then:
        result == expectedResult
        context.builder.toString() == expectedContent
        context.isTruncated() == !expectedResult

        where:
        value              | budget | expectedResult | expectedContent
        0.0f               | -1     | true           | "0.0"
        0.0f               | 2      | false          | ".."
        0.0f               | 3      | true           | "0.0"
        Float.NaN          | -1     | true           | "NaN"
        Float.NaN          | 3      | true           | "NaN"
        Float.POSITIVE_INFINITY | -1 | true          | "Infinity"
        Float.NEGATIVE_INFINITY | -1 | true          | "-Infinity"
        -1.0f              | 3      | false          | "..."
        1.5f               | 3      | true           | "1.5"
        1.5f               | 0      | false          | ""
    }

    def "appendWithBudget for float with tiny budget keeps consistent output across radix and bit-pattern sources"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder())
        String floatText = Float.toString(value)

        when:
        boolean result = appendPrimitiveWithBudget(context, value, 0, 3)

        then:
        result == (floatText.length() <= 3)
        context.builder.toString() == tinyBudgetExpected(floatText, 3)

        where:
        value << [
            0.1f,
            1e-3f,
            Float.intBitsToFloat(0x00000001),
            Float.intBitsToFloat(0x3F800000),
            Float.intBitsToFloat(0b00111101110011001100110011001101),
            Float.intBitsToFloat(0x3F800000),
            Float.intBitsToFloat(0x41200000),
            Float.intBitsToFloat(0x80000000 as int),
        ]
    }

    def "appendWithBudget for double returns correct result across special and boundary values and latches truncated on every overflow row"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder())

        when:
        boolean result = appendPrimitiveWithBudget(context, value, 0, budget)

        then:
        result == expectedResult
        context.builder.toString() == expectedContent
        context.isTruncated() == !expectedResult

        where:
        value                    | budget | expectedResult | expectedContent
        0.0d                     | -1     | true           | "0.0"
        0.0d                     | 2      | false          | ".."
        0.0d                     | 3      | true           | "0.0"
        Double.NaN               | -1     | true           | "NaN"
        Double.NaN               | 3      | true           | "NaN"
        Double.POSITIVE_INFINITY | -1     | true           | "Infinity"
        Double.NEGATIVE_INFINITY | -1     | true           | "-Infinity"
        -1.0d                    | 3      | false          | "..."
        1.5d                     | 3      | true           | "1.5"
        1.5d                     | 0      | false          | ""
    }

    def "appendWithBudget for double with tiny budget keeps consistent output across radix and bit-pattern sources"() {
        given:
        def context = new StringBuilderWithContext(new StringBuilder())
        String doubleText = Double.toString(value)

        when:
        boolean result = appendPrimitiveWithBudget(context, value, 0, 3)

        then:
        result == (doubleText.length() <= 3)
        context.builder.toString() == tinyBudgetExpected(doubleText, 3)

        where:
        value << [
            0.1d,
            1e-6d,
            Double.longBitsToDouble(0x0000000000000001L),
            Double.longBitsToDouble(0x3FF0000000000000L),
            Double.longBitsToDouble(0b0011111110111001100110011001100110011001100110011001100110011010L),
            Double.longBitsToDouble(0x3FF0000000000000L),
            Double.longBitsToDouble(0x4024000000000000L),
            Double.longBitsToDouble(0x8000000000000000L),
        ]
    }

    def "after each append, force-marker or render action the builder length is within maxMessageLength under every budget"() {
        given: "a fresh context configured to the budget under test"
        def context = new StringBuilderWithContext(new StringBuilder())
        context.setMaxMessageLength(budget)

        when:
        perform(context, action)

        then:
        context.builder.length() <= budget

        where: "every budget crossed with every action"
        [budget, action] << [[0, 1, 2, 3, 7, 16], LengthAction.values().toList()].combinations()
    }

    def "resolveRenderer for Integer renders its decimal text"() {
        given:
        def builder = new StringBuilder()
        def context = contextWithBudget(builder, 2)

        when:
        StringBuilderWithContext.resolveRenderer(Integer).render(context, Integer.valueOf(42))

        then:
        builder.toString() == "42"
    }

    def "resolveRenderer selects the branch-specific singleton for each remaining renderer branch"() {
        when:
        def renderer = StringBuilderWithContext.resolveRenderer(type)

        then:
        renderer.is(expected)

        where:
        type           || expected
        String[].class || ObjectArrayRenderer.INSTANCE
        ArrayList      || CollectionRenderer.INSTANCE
        HashMap        || MapRenderer.INSTANCE
        Thread.State   || StringBuilderWithContext.ENUM_RENDERER
        String         || StringBuilderWithContext.CHAR_SEQUENCE_RENDERER
        BigInteger     || StringBuilderWithContext.NUMBER_OR_WHITELIST_RENDERER
        Object         || IdentityRenderer.INSTANCE
    }

    def "RENDERER_CACHE memoizes the resolved renderer and never yields a null computeValue result"() {
        given: "evict any value other tests cached for this type so computeValue actually runs here, not a stale memoized hit"
        StringBuilderWithContext.RENDERER_CACHE.remove(ArrayList)

        when: "the ClassValue cache computes the renderer for the type"
        def cached = StringBuilderWithContext.RENDERER_CACHE.get(ArrayList)

        then:
        cached.is(CollectionRenderer.INSTANCE)

        and:
        StringBuilderWithContext.RENDERER_CACHE.get(ArrayList).is(cached)
    }

    private enum LengthAction {
        LONG_TEXT, EMOJI_TEXT, LONG_MINIMUM, NEGATIVE_INFINITY_FLOAT, AUDIT_MARKER, RENDER_TRUNCATION_MARKER,
        RENDER_INT_ARRAY, RENDER_MAP
    }

    private static void perform(StringBuilderWithContext context, LengthAction action) {
        switch (action) {
            case LengthAction.LONG_TEXT -> { context.append("x".repeat(64)) }
            case LengthAction.EMOJI_TEXT -> { context.append("😀".repeat(8)) }
            case LengthAction.LONG_MINIMUM -> { context.append(Long.MIN_VALUE) }
            case LengthAction.NEGATIVE_INFINITY_FLOAT -> { context.append(Float.NEGATIVE_INFINITY) }
            case LengthAction.AUDIT_MARKER -> { context.forceAppendAuditMarker("...[SOE]") }
            case LengthAction.RENDER_TRUNCATION_MARKER -> { context.markRenderTruncation() }
            case LengthAction.RENDER_INT_ARRAY -> { context.render([1, 2, 3] as int[]) }
            case LengthAction.RENDER_MAP -> { context.render(["a": "b"]) }
        }
    }

    private static boolean appendTextWithBudget(
            StringBuilderWithContext context, String text, int objectStartLength, int objectBudgetLimit) {
        context.setMaxMessageLength(safeMaxLength(objectStartLength, objectBudgetLimit))
        context.append(text)
    }

    private static boolean appendTextWithBudget(
            StringBuilderWithContext context, CharSequence value, int objectStartLength, int objectBudgetLimit) {
        context.setMaxMessageLength(safeMaxLength(objectStartLength, objectBudgetLimit))
        context.append(value)
    }

    private static boolean appendPrimitiveWithBudget(
            StringBuilderWithContext context, Object value, int objectStartLength, int objectBudgetLimit) {
        context.setMaxMessageLength(safeMaxLength(objectStartLength, objectBudgetLimit))
        if (value instanceof Boolean) { return context.append((boolean) value) }
        if (value instanceof Byte) { return context.append((byte) value) }
        if (value instanceof Character) { return context.append((char) value) }
        if (value instanceof Short) { return context.append((short) value) }
        if (value instanceof Integer) { return context.append((int) value) }
        if (value instanceof Long) { return context.append((long) value) }
        if (value instanceof Float) { return context.append((float) value) }
        if (value instanceof Double) { return context.append((double) value) }
        throw new IllegalArgumentException("Unsupported primitive wrapper: " + value)
    }

    private static int safeMaxLength(int objectStartLength, int objectBudgetLimit) {
        return objectBudgetLimit < 0 ? Integer.MAX_VALUE : objectStartLength + objectBudgetLimit
    }

    private static String tinyBudgetExpected(String rendered, int budget) {
        if (budget <= 0) {
            return ""
        }
        if (rendered.length() <= budget) {
            return rendered
        }
        if (budget >= StringBuilderWithContext.TRUNCATION_SUFFIX_LENGTH) {
            return StringBuilderWithContext.TRUNCATION_SUFFIX
        }
        return StringBuilderWithContext.TRUNCATION_SUFFIX.substring(0, budget)
    }

    private static String render(Closure<?> call) {
        def builder = new StringBuilder()
        call(builder)
        builder.toString()
    }

    private static boolean appendObjectTo(
            StringBuilder builder,
            Object value,
            int maxObjectLength,
            int objectStartLength) {
        def context = new StringBuilderWithContext(builder)
        context.setMaxMessageLength(safeMaxLength(objectStartLength, maxObjectLength))
        context.appendObjectTo(value)
    }
}
