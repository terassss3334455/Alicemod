package net.teramods.alicemod.uecs.model;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record PresenceObservation(
        PresenceKey key,
        String className,
        String classLoaderName,
        String modId,
        String registryId,
        String dimension,
        UUID owner,
        int runtimeId,
        Set<PresenceState> states,
        Map<String, String> attributes,
        long observedTick) {

    public PresenceObservation {
        if (key == null) key = new PresenceKey(PresenceKind.UNKNOWN, "unknown");
        className = safe(className);
        classLoaderName = safe(classLoaderName);
        modId = safe(modId);
        registryId = safe(registryId);
        dimension = safe(dimension);
        EnumSet<PresenceState> stateCopy = EnumSet.noneOf(PresenceState.class);
        if (states != null) stateCopy.addAll(states);
        if (stateCopy.isEmpty()) stateCopy.add(PresenceState.UNKNOWN);
        states = Collections.unmodifiableSet(stateCopy);
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
        observedTick = Math.max(0L, observedTick);
    }

    private static String safe(String value) {
        if (value == null || value.isBlank()) return "unknown";
        return value.length() > 512 ? value.substring(0, 512) : value;
    }
}
