package net.teramods.alicemod.uecs.model;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record PresenceRecord(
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
        long firstObservedMillis,
        long lastObservedMillis,
        long lastObservedTick) {

    public PresenceRecord {
        EnumSet<PresenceState> stateCopy = EnumSet.noneOf(PresenceState.class);
        if (states != null) stateCopy.addAll(states);
        if (stateCopy.isEmpty()) stateCopy.add(PresenceState.UNKNOWN);
        states = Collections.unmodifiableSet(stateCopy);
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }
}
