package org.libprunus.ai.admission;

import static org.libprunus.ai.admission.SlotSettlement.RECOVERY;
import static org.libprunus.ai.admission.SlotSettlement.RELEASE;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.routing.PhysicalSlot;
import org.libprunus.ai.routing.SlotRegistration;

public final class LocalSlotAuthority implements SlotAuthority {

    private static final String INVALID_VERIFIED_EMPTY_SLOTS = "Invalid verified empty slots";

    private final SlotRegistration registration;
    private final Map<PhysicalSlot, SlotState> slots;

    private LocalSlotAuthority(
            SlotRegistration registration,
            Set<PhysicalSlot> verifiedEmptySlots,
            Map<PhysicalSlot, SlotReservation> recoveryReservations) {
        this.registration = registration;
        Map<PhysicalSlot, SlotState> configuredSlots =
                HashMap.newHashMap(registration.exclusiveLimits().size());
        for (PhysicalSlot slot : registration.exclusiveLimits().keySet()) {
            SlotReservation prior = recoveryReservations.get(slot);
            Occupancy occupancy = prior == null
                    ? verifiedEmptySlots.contains(slot) ? Empty.INSTANCE : UnknownReservation.INSTANCE
                    : new Recovering(prior);
            configuredSlots.put(slot, new SlotState(occupancy));
        }
        slots = Map.copyOf(configuredSlots);
    }

    public static LocalSlotAuthority create(SlotRegistration registration, Set<PhysicalSlot> verifiedEmptySlots) {
        return create(registration, verifiedEmptySlots, Map.of());
    }

    /** Restores previously retained authority facts for slots that require recovery. */
    static LocalSlotAuthority create(
            SlotRegistration registration,
            Set<PhysicalSlot> verifiedEmptySlots,
            Map<PhysicalSlot, SlotReservation> recoveryReservations) {
        BuilderLifecycle.require(registration, "slot registration", DEFAULT);
        Set<PhysicalSlot> exclusiveSlots = registration.exclusiveLimits().keySet();
        BuilderLifecycle.require(verifiedEmptySlots, "verified empty slots", DEFAULT, INVALID_VERIFIED_EMPTY_SLOTS);
        if (verifiedEmptySlots.size() > exclusiveSlots.size()) {
            throw RuleRefusal.refused(
                    RefusalRule.INVALID_INPUT,
                    "verified empty slots",
                    new IllegalArgumentException(INVALID_VERIFIED_EMPTY_SLOTS));
        }
        for (Object key : verifiedEmptySlots) {
            if (!(key instanceof PhysicalSlot slot) || !exclusiveSlots.contains(slot)) {
                throw RuleRefusal.refused(
                        RefusalRule.INVALID_INPUT,
                        "verified empty slots",
                        new IllegalArgumentException(INVALID_VERIFIED_EMPTY_SLOTS));
            }
        }
        requireRecoveryReservations(registration, exclusiveSlots, verifiedEmptySlots, recoveryReservations);
        return new LocalSlotAuthority(registration, verifiedEmptySlots, recoveryReservations);
    }

    private static void requireRecoveryReservations(
            SlotRegistration registration,
            Set<PhysicalSlot> exclusiveSlots,
            Set<PhysicalSlot> verifiedEmptySlots,
            Map<PhysicalSlot, SlotReservation> recoveryReservations) {
        String subject = "recovery reservations";
        BuilderLifecycle.require(recoveryReservations, subject, DEFAULT, PLURAL);
        if (recoveryReservations.size() > exclusiveSlots.size() - verifiedEmptySlots.size()) {
            throw DEFAULT.invalid(RefusalRule.INVALID_INPUT, subject, "Invalid recovery reservations");
        }
        for (Map.Entry<?, ?> entry : recoveryReservations.entrySet()) {
            if (!(entry.getKey() instanceof PhysicalSlot physical)
                    || !(entry.getValue() instanceof SlotReservation reservation)
                    || !exclusiveSlots.contains(physical)
                    || verifiedEmptySlots.contains(physical)
                    || !physical.equals(reservation.request().slot().physical())
                    || !reservation.request().registeredWith(registration)) {
                throw DEFAULT.invalid(RefusalRule.INVALID_INPUT, subject, "Invalid recovery reservations");
            }
        }
    }

    public SlotReleaseResult recover(SlotReservation prior, SlotRelease recovery) {
        BuilderLifecycle.require(
                prior != null && recovery != null, "prior reservation and recovery release", DEFAULT, PLURAL);
        if (!prior.matchesOriginal(recovery.reservation())) {
            return refuseSettlement(RECOVERY);
        }
        return recover(recovery);
    }

    @Override
    public SlotReleaseResult recover(SlotRelease recovery) {
        return settle(BuilderLifecycle.require(recovery, "slot recovery", DEFAULT), RECOVERY);
    }

    @Override
    public SlotHolding hold(SlotReservationRequest request) {
        BuilderLifecycle.require(request, "slot request", DEFAULT);
        SlotState state = slots.get(request.slot().physical());
        return state == null
                ? RuleRefusal.refused(
                        RefusalRule.UNREGISTERED_PHYSICAL_SLOT, "slot hold", new SlotHolding.Unavailable())
                : state.hold(request, registration);
    }

    @Override
    public SlotReading held(PhysicalSlot slot) {
        BuilderLifecycle.require(slot, "physical slot", DEFAULT);
        SlotState state = slots.get(slot);
        return state == null
                ? RuleRefusal.refused(
                        RefusalRule.UNREGISTERED_PHYSICAL_SLOT, "slot reading", new SlotReading.Unavailable())
                : state.held();
    }

    @Override
    public SlotReleaseResult release(SlotRelease release) {
        return settle(BuilderLifecycle.require(release, "slot release", DEFAULT), RELEASE);
    }

    private SlotReleaseResult settle(SlotRelease release, SlotSettlement settlement) {
        SlotReservation supplied = release.reservation();
        SlotState state = slots.get(supplied.request().slot().physical());
        if (state == null) {
            return release.proof().appliesTo(supplied)
                    ? RuleRefusal.refused(
                            RefusalRule.UNREGISTERED_PHYSICAL_SLOT, settlement.subject(), SlotReleaseResult.UNAVAILABLE)
                    : refuseSettlement(settlement);
        }
        if (!supplied.request().registeredWith(registration)) {
            return refuseSettlement(settlement);
        }
        return state.settle(release, settlement);
    }

    private static SlotReleaseResult refuseSettlement(SlotSettlement settlement) {
        return RuleRefusal.refused(RefusalRule.ORIGINAL_RESERVATION, settlement.subject(), SlotReleaseResult.REFUSED);
    }

    private sealed interface Occupancy permits Empty, Occupied, RecoveryRequired {}

    private enum Empty implements Occupancy {
        INSTANCE
    }

    private sealed interface RecoveryRequired extends Occupancy permits UnknownReservation, Recovering {}

    private enum UnknownReservation implements RecoveryRequired {
        INSTANCE
    }

    private record Occupied(SlotReservation reservation) implements Occupancy {}

    private record Recovering(SlotReservation reservation) implements RecoveryRequired {}

    private static final class SlotState {

        private Occupancy occupancy;
        private @Nullable SlotRelease lastRelease;

        private SlotState(Occupancy occupancy) {
            this.occupancy = occupancy;
        }

        private synchronized SlotHolding hold(SlotReservationRequest request, SlotRegistration registration) {
            if (!request.registeredWith(registration)) {
                return RuleRefusal.refused(RefusalRule.REGISTRATION, "slot hold", new SlotHolding.Unavailable());
            }
            return switch (occupancy) {
                case Empty.INSTANCE -> reserve(request);
                case RecoveryRequired _ ->
                    RuleRefusal.refused(RefusalRule.RECOVERY_REQUIRED, "slot hold", new SlotHolding.Unavailable());
                case Occupied occupied -> {
                    SlotReservation existing = occupied.reservation();
                    yield existing.request().equals(request)
                            ? new SlotHolding.Held(existing)
                            : RuleRefusal.refused(RefusalRule.OCCUPANCY, "slot hold", new SlotHolding.Busy());
                }
            };
        }

        private SlotHolding reserve(SlotReservationRequest request) {
            SlotReservation reservation =
                    new SlotReservation(new SlotReservationId(UUID.randomUUID().toString()), request);
            occupancy = new Occupied(reservation);
            return new SlotHolding.Held(reservation);
        }

        private synchronized SlotReading held() {
            return switch (occupancy) {
                case Empty.INSTANCE -> new SlotReading.Empty();
                case RecoveryRequired _ ->
                    RuleRefusal.refused(RefusalRule.RECOVERY_REQUIRED, "slot reading", new SlotReading.Unavailable());
                case Occupied occupied -> new SlotReading.Held(occupied.reservation());
            };
        }

        private synchronized SlotReleaseResult settle(SlotRelease release, SlotSettlement settlement) {
            if (release.equals(lastRelease)) {
                return SlotReleaseResult.ALREADY_RELEASED;
            }
            @Nullable
            SlotReservation original = switch (occupancy) {
                case Occupied occupied -> settlement == RELEASE ? occupied.reservation() : null;
                case Recovering recovering -> settlement == RECOVERY ? recovering.reservation() : null;
                case UnknownReservation _, Empty _ -> null;
            };
            if (original == null
                    || !release.reservation().equals(original)
                    || !release.proof().appliesTo(original)) {
                return refuseSettlement(settlement);
            }
            lastRelease = release;
            occupancy = Empty.INSTANCE;
            return SlotReleaseResult.RELEASED;
        }
    }
}
