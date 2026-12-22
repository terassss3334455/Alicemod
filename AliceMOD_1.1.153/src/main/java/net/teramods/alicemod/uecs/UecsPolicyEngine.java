package net.teramods.alicemod.uecs;

import net.teramods.alicemod.uecs.model.*;

/** Read-only policy evaluator. UECS does not gain destructive authority from observation. */
public final class UecsPolicyEngine {
    private UecsPolicyEngine() { }

    public static UecsControlDecision assess(PresenceKind kind, PresenceCapability capability) {
        PresenceKind safeKind = kind == null ? PresenceKind.UNKNOWN : kind;
        PresenceCapability safeCapability = capability == null ? PresenceCapability.OBSERVE : capability;
        CapabilityAvailability availability = PresenceCapabilityProfile.forKind(safeKind).get(safeCapability);
        boolean observational = safeCapability == PresenceCapability.DISCOVER
                || safeCapability == PresenceCapability.IDENTIFY
                || safeCapability == PresenceCapability.OBSERVE
                || safeCapability == PresenceCapability.TRACE;
        if (observational && availability != CapabilityAvailability.UNAVAILABLE) {
            return new UecsControlDecision(safeCapability, availability, true,
                    "Observation only; no gameplay state is modified");
        }
        return new UecsControlDecision(safeCapability, availability, false,
                "No UECS destructive or restorative authority is registered; existing dedicated subsystem remains authoritative");
    }
}
