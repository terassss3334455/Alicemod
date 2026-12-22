package net.teramods.alicemod.uecs.model;

/** Independent observations; a removed world object may still have a render or network replica. */
public enum PresenceState {
    CREATED,
    REGISTERED,
    ACTIVE,
    TICKING,
    RENDERED,
    NETWORK_PRESENT,
    PERSISTED,
    REMOVAL_REQUESTED,
    REMOVED,
    REGENERATED,
    UNKNOWN
}
