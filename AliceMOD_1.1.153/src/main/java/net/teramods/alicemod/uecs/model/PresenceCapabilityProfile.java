package net.teramods.alicemod.uecs.model;

import java.util.EnumMap;
import java.util.Map;

public final class PresenceCapabilityProfile {
    private final Map<PresenceCapability, CapabilityAvailability> values;

    private PresenceCapabilityProfile(Map<PresenceCapability, CapabilityAvailability> values) {
        EnumMap<PresenceCapability, CapabilityAvailability> copy = new EnumMap<>(PresenceCapability.class);
        copy.putAll(values);
        for (PresenceCapability capability : PresenceCapability.values())
            copy.putIfAbsent(capability, CapabilityAvailability.UNKNOWN);
        this.values = Map.copyOf(copy);
    }

    public CapabilityAvailability get(PresenceCapability capability) {
        return values.getOrDefault(capability, CapabilityAvailability.UNKNOWN);
    }

    public Map<PresenceCapability, CapabilityAvailability> values() { return values; }

    public static PresenceCapabilityProfile forKind(PresenceKind kind) {
        EnumMap<PresenceCapability, CapabilityAvailability> map = new EnumMap<>(PresenceCapability.class);
        map.put(PresenceCapability.DISCOVER, CapabilityAvailability.AVAILABLE);
        map.put(PresenceCapability.IDENTIFY, CapabilityAvailability.PARTIAL);
        map.put(PresenceCapability.OBSERVE, CapabilityAvailability.AVAILABLE);
        map.put(PresenceCapability.TRACE, CapabilityAvailability.PARTIAL);
        map.put(PresenceCapability.QUIESCE, CapabilityAvailability.UNAVAILABLE);
        map.put(PresenceCapability.REMOVE, CapabilityAvailability.UNAVAILABLE);
        map.put(PresenceCapability.VERIFY, CapabilityAvailability.PARTIAL);
        map.put(PresenceCapability.PERSIST, CapabilityAvailability.PARTIAL);
        map.put(PresenceCapability.RESTORE, CapabilityAvailability.UNAVAILABLE);

        if (kind == PresenceKind.ENTITY) {
            map.put(PresenceCapability.IDENTIFY, CapabilityAvailability.AVAILABLE);
            map.put(PresenceCapability.REMOVE, CapabilityAvailability.PARTIAL);
            map.put(PresenceCapability.PERSIST, CapabilityAvailability.PARTIAL);
        } else if (kind == PresenceKind.CUSTOM_ACTOR) {
            map.put(PresenceCapability.IDENTIFY, CapabilityAvailability.AVAILABLE);
            map.put(PresenceCapability.PERSIST, CapabilityAvailability.AVAILABLE);
            map.put(PresenceCapability.REMOVE, CapabilityAvailability.UNAVAILABLE);
        } else if (kind == PresenceKind.BLOCK_ENTITY) {
            map.put(PresenceCapability.IDENTIFY, CapabilityAvailability.PARTIAL);
            map.put(PresenceCapability.PERSIST, CapabilityAvailability.AVAILABLE);
        } else if (kind == PresenceKind.CUSTOM_OBJECT || kind == PresenceKind.RENDER_ONLY
                || kind == PresenceKind.NETWORK_REPLICA || kind == PresenceKind.HUD
                || kind == PresenceKind.PARTICLE || kind == PresenceKind.TASK
                || kind == PresenceKind.THREAD) {
            map.put(PresenceCapability.IDENTIFY, CapabilityAvailability.PARTIAL);
            map.put(PresenceCapability.OBSERVE, CapabilityAvailability.PARTIAL);
            map.put(PresenceCapability.TRACE, CapabilityAvailability.PARTIAL);
            map.put(PresenceCapability.PERSIST, CapabilityAvailability.UNKNOWN);
        }
        return new PresenceCapabilityProfile(map);
    }
}
