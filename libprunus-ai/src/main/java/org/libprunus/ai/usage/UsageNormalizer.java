package org.libprunus.ai.usage;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.Validation.USAGE;
import static org.libprunus.ai.usage.Dimension.CACHE_READ;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE_FIVE_MINUTES;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE_ONE_HOUR;
import static org.libprunus.ai.usage.Dimension.ORDINARY_INPUT;
import static org.libprunus.ai.usage.Dimension.TOTAL_INPUT;
import static org.libprunus.ai.usage.QuantitySource.DERIVED;
import static org.libprunus.ai.usage.QuantitySource.PROVIDER_FIELD;
import static org.libprunus.ai.usage.QuantitySource.VERIFIED_ZERO;
import static org.libprunus.ai.usage.UsageIssue.COUNT_INVALID;
import static org.libprunus.ai.usage.UsageIssue.DERIVED_COUNT_OUT_OF_RANGE;
import static org.libprunus.ai.usage.UsageIssue.USAGE_PARTITION_CONFLICT;
import static org.libprunus.ai.usage.UsageIssue.WRITE_CONTAINER_INVALID;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class UsageNormalizer {

    private static final Set<Dimension> INPUT_PARTITION = Set.of(TOTAL_INPUT, ORDINARY_INPUT, CACHE_READ, CACHE_WRITE);
    private static final Quantity.NotApplicable NOT_APPLICABLE = new Quantity.NotApplicable();
    private static final Quantity.Reported ZERO = new Quantity.Reported(0, VERIFIED_ZERO);

    private UsageNormalizer() {}

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds).usageLexemeLength());
    }

    @NotApi
    public enum InputPartition {
        TOTAL_INCLUDES_DISJOINT_CACHE,
        ORDINARY_EXCLUDES_DISJOINT_CACHE,
        UNVERIFIED
    }

    @NotApi
    public enum WriteContainer {
        ABSENT,
        OBJECT,
        NULL,
        NON_OBJECT,
        NOT_APPLICABLE
    }

    @NotApi
    public static final class Builder {

        private final EnumMap<Dimension, Quantity> original = new EnumMap<>(Dimension.class);
        private final int usageLexemeLength;
        private @Nullable EnumMap<Dimension, RefusalRule> invalid;
        private @Nullable InputPartition partition;
        private @Nullable WriteContainer container;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder(int usageLexemeLength) {
            this.usageLexemeLength = usageLexemeLength;
        }

        public Builder number(Dimension dimension, CharSequence lexeme) {
            lifecycle.requireOpen(DEFAULT, "usage normalizer");
            BuilderLifecycle.require(dimension, "dimension", USAGE);
            if (original.containsKey(dimension)) {
                throw duplicateObservation();
            }
            BuilderLifecycle.require(lexeme, "count lexeme", USAGE);
            if (lexeme.length() > usageLexemeLength) {
                invalidCount(dimension, RefusalRule.UTF16_LENGTH_LIMIT);
                return this;
            }
            long value = ObservationLexeme.count(lexeme);
            if (value < 0) {
                invalidCount(
                        dimension, value == ObservationLexeme.OVERFLOW ? RefusalRule.OVERFLOW : RefusalRule.FORMAT);
            } else {
                original.put(dimension, new Quantity.Reported(value, PROVIDER_FIELD));
            }
            return this;
        }

        /** Records an explicit null count from the source. */
        public Builder nullCount(Dimension dimension) {
            return observe(dimension, NormalizedUsage.UNREPORTED);
        }

        /** Registers a zero established by independent evidence. */
        public Builder verifiedZero(Dimension dimension) {
            return observe(dimension, ZERO);
        }

        public Builder notApplicable(Dimension dimension) {
            return observe(dimension, NOT_APPLICABLE);
        }

        public Builder inputPartition(InputPartition value) {
            lifecycle.requireOpen(DEFAULT, "usage normalizer");
            partition = BuilderLifecycle.require(value, "input partition", USAGE);
            return this;
        }

        public Builder writeContainer(WriteContainer value) {
            lifecycle.requireOpen(DEFAULT, "usage normalizer");
            container = BuilderLifecycle.require(value, "write container", USAGE);
            return this;
        }

        public NormalizedUsage build() {
            lifecycle.consume(DEFAULT, "usage normalizer");
            InputPartition inputPartition = BuilderLifecycle.require(partition, "input partition", DEFAULT);
            WriteContainer writeContainer = BuilderLifecycle.require(container, "write container", DEFAULT);
            NormalizedUsage.Builder result = NormalizedUsage.builder(original);
            if (invalid != null) {
                invalid.forEach((dimension, rule) -> RuleRefusal.record(
                        rule, dimension.name().toLowerCase(Locale.ROOT).replace('_', ' ')));
                result.check(new UsageCheck(COUNT_INVALID, invalid.keySet()));
            }
            WriteTierShape shape = normalizeWrites(writeContainer, result);
            deriveInput(inputPartition, shape, result);
            return result.buildNormalized(shape);
        }

        private void invalidCount(Dimension dimension, RefusalRule rule) {
            original.put(dimension, NormalizedUsage.UNREPORTED);
            if (invalid == null) {
                invalid = new EnumMap<>(Dimension.class);
            }
            invalid.put(dimension, rule);
        }

        private Builder observe(Dimension dimension, Quantity value) {
            lifecycle.requireOpen(DEFAULT, "usage normalizer");
            if (original.putIfAbsent(BuilderLifecycle.require(dimension, "dimension", USAGE), value) != null) {
                throw duplicateObservation();
            }
            return this;
        }

        private static IllegalArgumentException duplicateObservation() {
            return DEFAULT.invalid(RefusalRule.DUPLICATE, "observation dimension", "Duplicate observation dimension");
        }

        private WriteTierShape normalizeWrites(WriteContainer writeContainer, NormalizedUsage.Builder result) {
            return switch (writeContainer) {
                case ABSENT, NOT_APPLICABLE -> {
                    if (original.get(CACHE_WRITE_FIVE_MINUTES) instanceof Quantity.Reported
                            || original.get(CACHE_WRITE_ONE_HOUR) instanceof Quantity.Reported) {
                        yield writeConflict(result);
                    }
                    yield writeContainer == WriteContainer.ABSENT
                            ? WriteTierShape.ABSENT
                            : WriteTierShape.NOT_APPLICABLE;
                }
                case OBJECT -> normalizeObject(result);
                case NULL, NON_OBJECT -> {
                    RuleRefusal.record(RefusalRule.CONTAINER_FORMAT, "cache write");
                    result.check(new UsageCheck(WRITE_CONTAINER_INVALID, WriteTiers.TIERS));
                    yield WriteTierShape.INVALID_CONTAINER;
                }
            };
        }

        private WriteTierShape normalizeObject(NormalizedUsage.Builder result) {
            Quantity fiveMinutes = quantity(CACHE_WRITE_FIVE_MINUTES);
            Quantity oneHour = quantity(CACHE_WRITE_ONE_HOUR);
            Quantity total = quantity(CACHE_WRITE);
            if (!WriteTiers.compatibleTotal(fiveMinutes, oneHour, total)) {
                return writeConflict(result);
            }
            if (!(fiveMinutes instanceof Quantity.Reported five) || !(oneHour instanceof Quantity.Reported hour)) {
                return WriteTierShape.PARTIAL;
            }
            if (total instanceof Quantity.Reported) {
                return WriteTierShape.COMPLETE;
            }
            long sum = WriteTiers.sumOrOverflow(five.value(), hour.value());
            if (sum == WriteTiers.OVERFLOW) {
                RuleRefusal.record(RefusalRule.OVERFLOW, "cache write");
                result.check(new UsageCheck(DERIVED_COUNT_OUT_OF_RANGE, Set.of(CACHE_WRITE)));
                return WriteTierShape.COMPLETE;
            }
            result.derivedQuantity(CACHE_WRITE, new Quantity.Reported(sum, DERIVED));
            return WriteTierShape.COMPLETE;
        }

        private static WriteTierShape writeConflict(NormalizedUsage.Builder result) {
            RuleRefusal.record(RefusalRule.CONFLICT, "cache write");
            result.check(new UsageCheck(USAGE_PARTITION_CONFLICT, WriteTiers.WRITES));
            return WriteTierShape.CONFLICT;
        }

        private void deriveInput(InputPartition inputPartition, WriteTierShape shape, NormalizedUsage.Builder result) {
            if (inputPartition == InputPartition.UNVERIFIED) {
                return;
            }
            Quantity total = quantity(TOTAL_INPUT);
            Quantity ordinary = quantity(ORDINARY_INPUT);
            if (total instanceof Quantity.NotApplicable || ordinary instanceof Quantity.NotApplicable) {
                return;
            }
            Quantity read = applicableQuantity(quantity(CACHE_READ));
            Quantity write = applicableQuantity(effectiveWrite(shape, result));
            long ordinaryMinimum = observedMinimum(ordinary);
            long readMinimum = observedMinimum(read);
            long ceiling = total instanceof Quantity.Reported reported ? reported.value() : Long.MAX_VALUE;
            if (ordinaryMinimum > ceiling
                    || readMinimum > ceiling - ordinaryMinimum
                    || writesExceed(ceiling - ordinaryMinimum - readMinimum, write, shape, total)) {
                if (total instanceof Quantity.Reported) {
                    partitionConflict(result);
                } else {
                    RuleRefusal.record(RefusalRule.OVERFLOW, "input partition");
                    result.check(new UsageCheck(DERIVED_COUNT_OUT_OF_RANGE, Set.of(TOTAL_INPUT)));
                }
                return;
            }
            if (!(read instanceof Quantity.Reported) || !(write instanceof Quantity.Reported reportedWrite)) {
                return;
            }
            long cache = readMinimum + reportedWrite.value();
            if (total instanceof Quantity.Reported && ordinary instanceof Quantity.Reported) {
                if (ceiling - cache != ordinaryMinimum) {
                    partitionConflict(result);
                }
            } else if (inputPartition == InputPartition.TOTAL_INCLUDES_DISJOINT_CACHE
                    && total instanceof Quantity.Reported) {
                result.derivedQuantity(ORDINARY_INPUT, new Quantity.Reported(ceiling - cache, DERIVED));
            } else if (inputPartition == InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE
                    && ordinary instanceof Quantity.Reported) {
                result.derivedQuantity(TOTAL_INPUT, new Quantity.Reported(ordinaryMinimum + cache, DERIVED));
            }
        }

        private boolean writesExceed(long remaining, Quantity write, WriteTierShape shape, Quantity total) {
            if (write instanceof Quantity.Reported reported) {
                return reported.value() > remaining;
            }
            if (shape == WriteTierShape.COMPLETE) {
                // A complete breakdown lacks an effective total only when its sum exceeds the observation range.
                return total instanceof Quantity.Reported;
            }
            if (shape != WriteTierShape.PARTIAL) {
                return false;
            }
            long fiveMinutes = observedMinimum(quantity(CACHE_WRITE_FIVE_MINUTES));
            return fiveMinutes > remaining || observedMinimum(quantity(CACHE_WRITE_ONE_HOUR)) > remaining - fiveMinutes;
        }

        private static void partitionConflict(NormalizedUsage.Builder result) {
            RuleRefusal.record(RefusalRule.CONFLICT, "input partition");
            result.check(new UsageCheck(USAGE_PARTITION_CONFLICT, INPUT_PARTITION));
        }

        private static long observedMinimum(Quantity quantity) {
            return quantity instanceof Quantity.Reported reported ? reported.value() : 0;
        }

        private Quantity effectiveWrite(WriteTierShape shape, NormalizedUsage.Builder result) {
            if (shape.tierIssue() != null) {
                return NormalizedUsage.UNREPORTED;
            }
            Quantity.Reported derived = result.derivedCount(CACHE_WRITE);
            return derived == null ? quantity(CACHE_WRITE) : derived;
        }

        private static Quantity applicableQuantity(Quantity quantity) {
            return quantity instanceof Quantity.NotApplicable ? ZERO : quantity;
        }

        private Quantity quantity(Dimension dimension) {
            return original.getOrDefault(dimension, NormalizedUsage.UNREPORTED);
        }
    }
}
