package org.libprunus.document.archive;

import static org.libprunus.document.archive.ZipRefusal.MEMBER_LIMIT;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

public final class ZipRequest {
    private final ArchiveNames.Batch names;
    private final List<ZipMember> members;
    private final int memberCount;
    private final @Nullable ZipRefusal memberLimitRefusal;
    private final ZipLimits limits;
    private final ZipProtection protection;
    private final BooleanSupplier cancelled;

    private ZipRequest(Builder builder) {
        names = Objects.requireNonNull(builder.names, "names");
        limits = Objects.requireNonNull(builder.limits, "limits");
        protection = Objects.requireNonNull(builder.protection, "protection");
        cancelled = Objects.requireNonNull(builder.cancelled, "cancelled");
        List<ZipMember> supplied = Objects.requireNonNull(builder.members, "members");
        memberCount = supplied.size();
        memberLimitRefusal = memberCount > limits.maximumMembers() ? MEMBER_LIMIT : null;
        members = memberLimitRefusal == null ? List.copyOf(supplied) : List.of();
    }

    public static Builder builder() {
        return new Builder();
    }

    ArchiveNames.Batch names() {
        return names;
    }

    List<ZipMember> members() {
        return members;
    }

    int memberCount() {
        return memberCount;
    }

    @Nullable
    ZipRefusal memberLimitRefusal() {
        return memberLimitRefusal;
    }

    ZipLimits limits() {
        return limits;
    }

    ZipProtection protection() {
        return protection;
    }

    BooleanSupplier cancelled() {
        return cancelled;
    }

    public static final class Builder {
        private ArchiveNames.@Nullable Batch names;
        private @Nullable List<ZipMember> members;
        private @Nullable ZipLimits limits;
        private @Nullable ZipProtection protection;
        private @Nullable BooleanSupplier cancelled;

        private Builder() {}

        public Builder names(ArchiveNames.Batch names) {
            this.names = names;
            return this;
        }

        public Builder members(List<ZipMember> members) {
            this.members = members;
            return this;
        }

        public Builder limits(ZipLimits limits) {
            this.limits = limits;
            return this;
        }

        public Builder protection(ZipProtection protection) {
            this.protection = protection;
            return this;
        }

        public Builder cancelled(BooleanSupplier cancelled) {
            this.cancelled = cancelled;
            return this;
        }

        public ZipRequest build() {
            return new ZipRequest(this);
        }
    }
}
