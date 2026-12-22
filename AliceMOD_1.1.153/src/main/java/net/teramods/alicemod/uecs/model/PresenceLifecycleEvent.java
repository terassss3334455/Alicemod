package net.teramods.alicemod.uecs.model;

public record PresenceLifecycleEvent(long timestampMillis, long serverTick, PresenceKey key,
                                     String operation, String detail) { }
