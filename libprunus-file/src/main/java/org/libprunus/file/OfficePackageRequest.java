package org.libprunus.file;

import java.nio.file.Path;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;

public final class OfficePackageRequest {
    public enum Format {
        STANDARD,
        MACRO_ENABLED
    }

    private final Format format;
    private final OfficeFileDetector detector;
    private final Path input;
    private final FileInspectionLimits limits;
    private final long maximumExpandedBytes;
    private final int maximumXmlDepth;
    private final OptionalLong maximumXmlNodes;
    private final BooleanSupplier cancelled;

    private OfficePackageRequest(Builder builder) {
        detector = Objects.requireNonNull(builder.detector, "detector");
        Format requested = builder.format;
        format = requested == null ? detector.format() : requested;
        input = Objects.requireNonNull(builder.input, "input");
        limits = Objects.requireNonNull(builder.limits, "limits");
        Long expanded = builder.maximumExpandedBytes;
        Integer depth = builder.maximumXmlDepth;
        Long nodes = builder.maximumXmlNodes;
        maximumExpandedBytes = expanded == null ? limits.maximumExpandedBytes() : expanded;
        maximumXmlDepth = depth == null ? limits.maximumOfficeXmlDepth() : depth;
        requireNonnegative(maximumExpandedBytes, "maximumExpandedBytes");
        requireNonnegative(maximumXmlDepth, "maximumXmlDepth");
        if (nodes != null) requireNonnegative(nodes, "maximumXmlNodes");
        maximumXmlNodes = nodes == null ? OptionalLong.empty() : OptionalLong.of(nodes);
        cancelled = builder.cancelled;
    }

    private static void requireNonnegative(long limit, String setting) {
        if (limit >= 0) return;
        FileInspectionRefusalLog.invalidSetting(FileInspectionRefusalLog.Stage.REQUEST, setting);
        throw new IllegalArgumentException("Office package limits must be nonnegative");
    }

    public static Builder builder() {
        return new Builder();
    }

    Format format() {
        return format;
    }

    OfficeFileDetector.Kind kind() {
        return detector.kind();
    }

    Path input() {
        return input;
    }

    FileInspectionLimits limits() {
        return limits;
    }

    long maximumExpandedBytes() {
        return maximumExpandedBytes;
    }

    int maximumXmlDepth() {
        return maximumXmlDepth;
    }

    OptionalLong maximumXmlNodes() {
        return maximumXmlNodes;
    }

    void checkCancelled() {
        if (cancelled.getAsBoolean()) throw new OfficePackageAbort.Cancelled();
    }

    public static final class Builder {
        private @Nullable Format format;
        private @Nullable OfficeFileDetector detector;
        private @Nullable Path input;
        private @Nullable FileInspectionLimits limits;
        private @Nullable Long maximumExpandedBytes;
        private @Nullable Integer maximumXmlDepth;
        private @Nullable Long maximumXmlNodes;
        private BooleanSupplier cancelled = () -> false;

        private Builder() {}

        public Builder detector(OfficeFileDetector detector) {
            this.detector = Objects.requireNonNull(detector);
            return this;
        }

        public Builder format(Format format) {
            this.format = Objects.requireNonNull(format);
            return this;
        }

        public Builder input(Path input) {
            this.input = Objects.requireNonNull(input);
            return this;
        }

        public Builder limits(FileInspectionLimits limits) {
            this.limits = Objects.requireNonNull(limits);
            return this;
        }

        @NotApi
        public Builder maximumExpandedBytes(long limit) {
            maximumExpandedBytes = limit;
            return this;
        }

        public Builder maximumXmlDepth(int limit) {
            maximumXmlDepth = limit;
            return this;
        }

        @NotApi
        public Builder maximumXmlNodes(long limit) {
            maximumXmlNodes = limit;
            return this;
        }

        @NotApi
        public Builder cancelled(BooleanSupplier cancelled) {
            this.cancelled = Objects.requireNonNull(cancelled);
            return this;
        }

        public OfficePackageRequest build() {
            return new OfficePackageRequest(this);
        }
    }
}
