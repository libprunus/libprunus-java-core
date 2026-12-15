package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.routing.SlotCandidate;
import org.libprunus.ai.routing.SlotGeneration;

public final class SlotReleaseProof {

    private final SlotReleaseBasis basis;
    private final SlotReservation reservation;
    private final Optional<SlotGeneration> replacement;

    private SlotReleaseProof(
            SlotReleaseBasis basis, SlotReservation reservation, Optional<SlotGeneration> replacement) {
        this.basis = basis;
        this.reservation = BuilderLifecycle.require(reservation, "original reservation", DEFAULT);
        if (basis == SlotReleaseBasis.VERIFIED_NEW_GENERATION) {
            BuilderLifecycle.requireValue(replacement, "replacement slot generation", DEFAULT);
        }
        this.replacement = replacement;
    }

    static SlotReleaseProof notHandedOff(SlotReservation reservation) {
        return new SlotReleaseProof(SlotReleaseBasis.NOT_HANDED_OFF, reservation, Optional.empty());
    }

    static SlotReleaseProof verifiedFinish(SlotReservation reservation) {
        return new SlotReleaseProof(SlotReleaseBasis.VERIFIED_FINISH, reservation, Optional.empty());
    }

    static SlotReleaseProof verifiedNewGeneration(SlotReservation reservation, SlotGeneration replacement) {
        return new SlotReleaseProof(
                SlotReleaseBasis.VERIFIED_NEW_GENERATION, reservation, Optional.ofNullable(replacement));
    }

    public SlotReleaseBasis basis() {
        return basis;
    }

    public SlotCandidate original() {
        return reservation.request().slot();
    }

    public Optional<SlotGeneration> replacement() {
        return replacement;
    }

    boolean appliesTo(SlotReservation original) {
        return reservation.matchesOriginal(original)
                && switch (basis) {
                    case NOT_HANDED_OFF, VERIFIED_FINISH -> true;
                    case VERIFIED_NEW_GENERATION -> newerThan(original().generation(), replacement.orElseThrow());
                };
    }

    static boolean newerThan(SlotGeneration original, SlotGeneration replacement) {
        return replacement.value() > original.value();
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof SlotReleaseProof proof
                && basis == proof.basis
                && reservation.matchesOriginal(proof.reservation)
                && replacement.equals(proof.replacement);
    }

    @Override
    public int hashCode() {
        return Objects.hash(basis, reservation, replacement);
    }
}
