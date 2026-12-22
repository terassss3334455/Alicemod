package net.teramods.alicemod.uecs.model;

/** Classification is descriptive; it does not imply that every kind is controllable. */
public enum PresenceKind {
    ENTITY,
    BLOCK_ENTITY,
    CUSTOM_ACTOR,
    CUSTOM_OBJECT,
    RENDER_ONLY,
    PARTICLE,
    HUD,
    NETWORK_REPLICA,
    PERSISTED_DATA,
    TASK,
    THREAD,
    UNKNOWN
}
