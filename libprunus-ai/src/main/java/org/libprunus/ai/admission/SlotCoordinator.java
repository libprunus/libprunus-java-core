package org.libprunus.ai.admission;

import static org.libprunus.ai.admission.SlotSettlement.RECOVERY;
import static org.libprunus.ai.admission.SlotSettlement.RELEASE;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.InstantSource;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.routing.PhysicalSlot;
import org.libprunus.ai.routing.SlotCandidate;

/** A local timeout alone never releases a reservation; the trusted host supplies the release or recovery basis. */
public final class SlotCoordinator {

    private final SlotAuthority authority;

    private SlotCoordinator(SlotAuthority authority) {
        this.authority = authority;
    }

    public static SlotCoordinator create(SlotAuthority authority) {
        BuilderLifecycle.require(authority, "slot authority", DEFAULT, "Slot authority is required");
        return new SlotCoordinator(authority);
    }

    SlotHolding hold(SlotReservationRequest request) {
        @Nullable SlotHolding result;
        try {
            result = authority.hold(request);
        } catch (RuntimeException _) {
            return RuleRefusal.refused(RefusalRule.AUTHORITY_FAILURE, "slot hold", new SlotHolding.Unavailable());
        }
        return switch (result) {
            case SlotHolding.Held held ->
                held.reservation().request().matchesOriginal(request)
                        ? held
                        : RuleRefusal.refused(
                                RefusalRule.RESERVATION_MISMATCH, "slot hold", new SlotHolding.Unavailable());
            case SlotHolding.Busy busy -> busy;
            case SlotHolding.Unavailable unavailable -> unavailable;
            case null ->
                RuleRefusal.refused(RefusalRule.MISSING_AUTHORITY_RESULT, "slot hold", new SlotHolding.Unavailable());
        };
    }

    public SlotReading held(PhysicalSlot physical) {
        @Nullable SlotReading result;
        try {
            result = authority.held(physical);
        } catch (RuntimeException _) {
            return RuleRefusal.refused(RefusalRule.AUTHORITY_FAILURE, "slot reading", new SlotReading.Unavailable());
        }
        return switch (result) {
            case SlotReading.Held held ->
                held.reservation().request().slot().physical().equals(physical)
                        ? held
                        : RuleRefusal.refused(
                                RefusalRule.PHYSICAL_SLOT_MISMATCH, "slot reading", new SlotReading.Unavailable());
            case SlotReading.Empty empty -> empty;
            case SlotReading.Unavailable unavailable -> unavailable;
            case null ->
                RuleRefusal.refused(
                        RefusalRule.MISSING_AUTHORITY_RESULT, "slot reading", new SlotReading.Unavailable());
        };
    }

    public Optional<SlotReservation> takeoverProbeReservation(PhysicalSlot physical, InstantSource clock) {
        BuilderLifecycle.require(physical, "physical slot", DEFAULT);
        BuilderLifecycle.require(clock, "takeover probe clock", DEFAULT);
        if (held(physical) instanceof SlotReading.Held held && takeoverProbeDue(held.reservation(), clock)) {
            return Optional.of(held.reservation());
        }
        return Optional.empty();
    }

    public SlotReleaseResult applyTakeoverProbeResult(SlotProbeResult result, InstantSource clock) {
        BuilderLifecycle.require(result, "takeover probe result", DEFAULT);
        BuilderLifecycle.require(clock, "takeover probe clock", DEFAULT);
        return switch (result) {
            case SlotProbeResult.Unavailable _ -> SlotReleaseResult.UNAVAILABLE;
            case SlotProbeResult.Inconclusive _ -> SlotReleaseResult.REFUSED;
            case SlotProbeResult.Conclusive(var original, var replacement) -> {
                if (!takeoverProbeDue(original, clock)) {
                    yield RuleRefusal.refused(RefusalRule.WINDOW, "takeover probe", SlotReleaseResult.REFUSED);
                }
                yield replacement.isPresent()
                        ? releaseVerifiedNewGeneration(original, replacement.orElseThrow())
                        : releaseVerifiedFinish(original);
            }
        };
    }

    private static boolean takeoverProbeDue(SlotReservation reservation, InstantSource clock) {
        return !clock.instant().isBefore(reservation.request().takeoverProbeAt());
    }

    public SlotReleaseResult releaseNotHandedOff(SlotReservation reservation) {
        return settle(new SlotRelease(reservation, SlotReleaseProof.notHandedOff(reservation)), RELEASE);
    }

    public SlotReleaseResult releaseVerifiedFinish(SlotReservation reservation) {
        return settle(new SlotRelease(reservation, SlotReleaseProof.verifiedFinish(reservation)), RELEASE);
    }

    public SlotReleaseResult releaseVerifiedNewGeneration(SlotReservation reservation, SlotCandidate replacement) {
        return settleVerifiedNewGeneration(reservation, replacement, RELEASE);
    }

    public SlotReleaseResult recoverNotHandedOff(SlotReservation reservation) {
        return settle(new SlotRelease(reservation, SlotReleaseProof.notHandedOff(reservation)), RECOVERY);
    }

    public SlotReleaseResult recoverVerifiedFinish(SlotReservation reservation) {
        return settle(new SlotRelease(reservation, SlotReleaseProof.verifiedFinish(reservation)), RECOVERY);
    }

    public SlotReleaseResult recoverVerifiedNewGeneration(SlotReservation reservation, SlotCandidate replacement) {
        return settleVerifiedNewGeneration(reservation, replacement, RECOVERY);
    }

    private SlotReleaseResult settleVerifiedNewGeneration(
            SlotReservation reservation, SlotCandidate replacement, SlotSettlement settlement) {
        SlotCandidate original = reservation.request().slot();
        if (!original.physical().equals(replacement.physical())) {
            return RuleRefusal.refused(RefusalRule.PHYSICAL_SLOT, settlement.subject(), SlotReleaseResult.REFUSED);
        }
        if (!SlotReleaseProof.newerThan(original.generation(), replacement.generation())) {
            return RuleRefusal.refused(RefusalRule.GENERATION, settlement.subject(), SlotReleaseResult.REFUSED);
        }
        return settle(
                new SlotRelease(
                        reservation, SlotReleaseProof.verifiedNewGeneration(reservation, replacement.generation())),
                settlement);
    }

    private SlotReleaseResult settle(SlotRelease release, SlotSettlement settlement) {
        @Nullable SlotReleaseResult result;
        try {
            result = switch (settlement) {
                case RELEASE -> authority.release(release);
                case RECOVERY -> authority.recover(release);
            };
        } catch (RuntimeException _) {
            return RuleRefusal.refused(
                    RefusalRule.AUTHORITY_FAILURE, settlement.subject(), SlotReleaseResult.UNAVAILABLE);
        }
        return result == null
                ? RuleRefusal.refused(
                        RefusalRule.MISSING_AUTHORITY_RESULT, settlement.subject(), SlotReleaseResult.UNAVAILABLE)
                : result;
    }
}
