package net.teramods.alicemod.uecs.model;

public record PresenceEdge(PresenceKey from, PresenceKey to, PresenceRelation relation,
                           long firstObservedTick, long lastObservedTick) { }
