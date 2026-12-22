package net.teramods.alicemod.sovereign;

import java.util.UUID;

/** Immutable context passed to explicitly registered compatibility adapters. */
public record SovereignErasureContext(UUID actorId, UUID targetId, String targetType, long requestedAtGameTime) { }
