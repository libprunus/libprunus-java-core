package org.libprunus.core.decimal;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class DecimalCalculation {

    private static final Logger LOGGER = LoggerFactory.getLogger(DecimalCalculation.class);
    private static final int MAX_DIGITS = 38;
    private static final int MAX_FRACTION = 6;
    public static final String PATTERN =
            "^-?(?=(?:[0-9]\\.?){1," + MAX_DIGITS + "}$)(?:0|[1-9][0-9]*)(?:\\.[0-9]{1," + MAX_FRACTION + "})?$";
    private static final Pattern DECIMAL = Pattern.compile(PATTERN);
    private static final Precision INTEGER = new Precision(0, RoundingMode.HALF_EVEN);

    public enum Operation {
        ADD,
        SUBTRACT,
        MULTIPLY,
        DIVIDE,
        ROUND,
        SUM
    }

    public record Precision(int scale, RoundingMode rounding) {}

    public record Budget(int maximumOperands, int maximumOutputCharacters) {}

    public sealed interface DecimalCalculationResult permits Value, Refusal {}

    public record Value(String decimal) implements DecimalCalculationResult {}

    public enum Refusal implements DecimalCalculationResult {
        INVALID_ARGUMENT,
        DIVISION_BY_ZERO,
        INEXACT,
        OUTPUT_TOO_LONG
    }

    private sealed interface Operands permits Accepted, InvalidCount {}

    private record Accepted(List<String> values) implements Operands {}

    private enum InvalidCount implements Operands {
        INSTANCE
    }

    private final Operation operation;
    private final Operands operands;
    private final @Nullable Precision precision;
    private final Budget budget;

    public DecimalCalculation(Operation operation, List<String> values, @Nullable Precision precision, Budget budget) {
        this.operation = operation;
        this.precision = precision;
        this.budget = budget;
        this.operands = validCount(operation, values.size(), budget)
                ? new Accepted(List.copyOf(values))
                : InvalidCount.INSTANCE;
    }

    public Operation operation() {
        return operation;
    }

    public List<String> values() {
        return switch (operands) {
            case Accepted accepted -> accepted.values();
            case InvalidCount ignored -> List.of();
        };
    }

    public @Nullable Precision precision() {
        return precision;
    }

    public Budget budget() {
        return budget;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof DecimalCalculation calculation
                && operation == calculation.operation
                && operands.equals(calculation.operands)
                && java.util.Objects.equals(precision, calculation.precision)
                && budget.equals(calculation.budget);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(operation, operands, precision, budget);
    }

    private static boolean validCount(Operation operation, int count, Budget budget) {
        return count <= budget.maximumOperands()
                && switch (operation) {
                    case ADD, SUBTRACT, MULTIPLY, DIVIDE -> count == 2;
                    case ROUND -> count == 1;
                    case SUM -> true;
                };
    }

    public static DecimalCalculationResult evaluate(DecimalCalculation calculation) {
        var operation = calculation.operation();
        var values = calculation.values();
        var precision =
                operation == Operation.ROUND && calculation.precision() == null ? INTEGER : calculation.precision();
        int limit = calculation.budget().maximumOutputCharacters();
        if (calculation.operands instanceof InvalidCount || (precision != null && precision.scale() < 0)) {
            return refuse(Refusal.INVALID_ARGUMENT);
        }
        if (limit < 1 || (precision != null && precision.scale() > 0 && precision.scale() > limit - 2)) {
            return refuse(Refusal.OUTPUT_TOO_LONG);
        }
        for (String value : values) {
            if (!valid(value)) {
                return refuse(Refusal.INVALID_ARGUMENT);
            }
        }
        try {
            if (operation == Operation.DIVIDE) {
                return divide(calculation);
            }
            Size width = Width.measure(calculation, precision);
            if (width instanceof Inexact) {
                return refuse(Refusal.INEXACT);
            }
            if (((Width) width).characters() > limit) {
                return refuse(Refusal.OUTPUT_TOO_LONG);
            }
            BigDecimal result = switch (operation) {
                case SUM -> {
                    BigDecimal sum = BigDecimal.ZERO;
                    for (String value : values) {
                        sum = sum.add(new BigDecimal(value));
                    }
                    yield sum;
                }
                case ADD -> new BigDecimal(values.getFirst()).add(new BigDecimal(values.getLast()));
                case SUBTRACT -> new BigDecimal(values.getFirst()).subtract(new BigDecimal(values.getLast()));
                case MULTIPLY -> new BigDecimal(values.getFirst()).multiply(new BigDecimal(values.getLast()));
                case ROUND -> new BigDecimal(values.getFirst());
                case DIVIDE -> throw new AssertionError(operation);
            };
            if (precision != null) {
                result = result.setScale(precision.scale(), precision.rounding());
            }
            return new Value(result.toPlainString());
        } catch (ArithmeticException inexact) {
            return refuse(Refusal.INEXACT);
        }
    }

    public static boolean valid(String text) {
        return text.length() <= MAX_DIGITS + 2 && DECIMAL.matcher(text).matches();
    }

    private sealed interface Size permits Width, Inexact {}

    private enum Inexact implements Size {
        INSTANCE
    }

    private record Width(long characters) implements Size {
        private static final int COLUMNS = 1
                + Math.max(
                        2 * MAX_DIGITS,
                        MAX_DIGITS
                                + MAX_FRACTION
                                + Integer.toString(Integer.MAX_VALUE).length());

        private static Width plain(int integral, long scale, boolean negative) {
            return new Width((negative ? 1L : 0L) + integral + (scale == 0 ? 0L : 1L + scale));
        }

        private static int fraction(String token) {
            int point = token.indexOf('.');
            return point < 0 ? 0 : token.length() - point - 1;
        }

        private static Size measure(DecimalCalculation calculation, @Nullable Precision precision) {
            long[] columns = new long[COLUMNS];
            int scale = 0;
            if (calculation.operation() == Operation.MULTIPLY) {
                String first = calculation.values().getFirst();
                String last = calculation.values().getLast();
                scale = fraction(first) + fraction(last);
                int sign = (first.charAt(0) == '-') == (last.charAt(0) == '-') ? 1 : -1;
                int offset = 0;
                for (int index = first.length() - 1; index >= 0; index--) {
                    char digit = first.charAt(index);
                    if (digit >= '0' && digit <= '9') {
                        accumulate(columns, offset++, last, sign * (digit - '0'));
                    }
                }
            } else {
                for (String token : calculation.values()) {
                    scale = Math.max(scale, fraction(token));
                }
                int operand = 0;
                for (String token : calculation.values()) {
                    int sign = token.charAt(0) == '-' ? -1 : 1;
                    if (calculation.operation() == Operation.SUBTRACT && operand == 1) {
                        sign = -sign;
                    }
                    accumulate(columns, scale - fraction(token), token, sign);
                    operand++;
                }
            }
            normalize(columns);
            boolean negative = columns[COLUMNS - 1] < 0;
            if (negative) {
                for (int index = 0; index < COLUMNS; index++) {
                    columns[index] = -columns[index];
                }
                normalize(columns);
            }
            int high = COLUMNS - 1;
            while (high > 0 && columns[high] == 0) {
                high--;
            }
            int integral = Math.max(1, high + 1 - scale);
            if (precision == null || precision.scale() >= scale) {
                return plain(integral, precision == null ? scale : precision.scale(), negative);
            }
            int cut = scale - precision.scale();
            boolean sticky = false;
            for (int index = 0; index < cut - 1; index++) {
                sticky |= columns[index] != 0;
            }
            long firstLost = columns[cut - 1];
            boolean lost = firstLost != 0 || sticky;
            if (lost && precision.rounding() == RoundingMode.UNNECESSARY) {
                return Inexact.INSTANCE;
            }
            int half = firstLost == 5 && sticky ? 1 : Long.compare(firstLost, 5L);
            boolean increment = lost && roundsUp(precision.rounding(), negative, half, columns[cut] % 2 != 0);
            if (increment) {
                int index = cut;
                while (columns[index] == 9) {
                    index++;
                }
                integral = Math.max(integral, index + 1 - scale);
            }
            return plain(integral, precision.scale(), negative && (high >= cut || increment));
        }

        private static void accumulate(long[] columns, int column, String token, int factor) {
            for (int index = token.length() - 1; index >= 0; index--) {
                char digit = token.charAt(index);
                if (digit >= '0' && digit <= '9') {
                    columns[column++] += factor * (digit - '0');
                }
            }
        }

        private static void normalize(long[] columns) {
            for (int index = 0; index < columns.length - 1; index++) {
                columns[index + 1] += Math.floorDiv(columns[index], 10L);
                columns[index] = Math.floorMod(columns[index], 10L);
            }
        }
    }

    private static boolean roundsUp(RoundingMode mode, boolean negative, int half, boolean odd) {
        return switch (mode) {
            case UP -> true;
            case DOWN, UNNECESSARY -> false;
            case CEILING -> !negative;
            case FLOOR -> negative;
            case HALF_UP -> half >= 0;
            case HALF_DOWN -> half > 0;
            case HALF_EVEN -> half > 0 || (half == 0 && odd);
        };
    }

    private static DecimalCalculationResult divide(DecimalCalculation request) {
        var left = new BigDecimal(request.values().getFirst());
        var right = new BigDecimal(request.values().getLast());
        if (right.signum() == 0) {
            return refuse(Refusal.DIVISION_BY_ZERO);
        }
        BigInteger numerator = left.unscaledValue().abs().multiply(BigInteger.TEN.pow(right.scale()));
        BigInteger denominator = right.unscaledValue().abs().multiply(BigInteger.TEN.pow(left.scale()));
        boolean negative = left.signum() * right.signum() < 0;
        var precision = request.precision();
        int scale;
        if (precision == null || precision.rounding() == RoundingMode.UNNECESSARY) {
            BigInteger reduced = denominator.divide(numerator.gcd(denominator));
            int twos = reduced.getLowestSetBit();
            reduced = reduced.shiftRight(twos);
            int fives = 0;
            BigInteger five = BigInteger.valueOf(5);
            while (reduced.mod(five).signum() == 0) {
                reduced = reduced.divide(five);
                fives++;
            }
            int exact = Math.max(twos, fives);
            if (!reduced.equals(BigInteger.ONE) || (precision != null && precision.scale() < exact)) {
                return refuse(Refusal.INEXACT);
            }
            scale = precision == null ? Math.max(exact, left.scale() - right.scale()) : precision.scale();
        } else {
            scale = precision.scale();
        }
        int integral = 1;
        BigInteger next = denominator.multiply(BigInteger.TEN);
        while (numerator.compareTo(next) >= 0) {
            integral++;
            next = next.multiply(BigInteger.TEN);
        }
        if (precision != null && scale <= MAX_DIGITS + MAX_FRACTION) {
            BigInteger unit = BigInteger.TEN.pow(scale);
            BigInteger toNext = next.subtract(numerator).multiply(unit);
            if (toNext.compareTo(denominator) < 0
                    && roundsUp(precision.rounding(), negative, denominator.compareTo(toNext.shiftLeft(1)), true)) {
                integral++;
            }
            if (negative) {
                BigInteger fromZero = numerator.multiply(unit);
                if (fromZero.compareTo(denominator) < 0
                        && !roundsUp(
                                precision.rounding(),
                                true,
                                fromZero.shiftLeft(1).compareTo(denominator),
                                false)) {
                    negative = false;
                }
            }
        }
        if (Width.plain(integral, scale, negative).characters()
                > request.budget().maximumOutputCharacters()) {
            return refuse(Refusal.OUTPUT_TOO_LONG);
        }
        BigDecimal quotient = precision == null ? left.divide(right) : left.divide(right, scale, precision.rounding());
        return new Value(quotient.toPlainString());
    }

    private static Refusal refuse(Refusal refusal) {
        LOGGER.debug("Decimal calculation refused: {}", refusal);
        return refusal;
    }
}
