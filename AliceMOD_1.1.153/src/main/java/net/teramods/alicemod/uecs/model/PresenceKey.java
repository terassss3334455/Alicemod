package net.teramods.alicemod.uecs.model;

import java.util.Objects;

public record PresenceKey(PresenceKind kind, String stableId) {
    public PresenceKey {
        kind = Objects.requireNonNullElse(kind, PresenceKind.UNKNOWN);
        stableId = Objects.requireNonNullElse(stableId, "unknown").trim();
        if (stableId.isEmpty()) stableId = "unknown";
        if (stableId.length() > 512) stableId = stableId.substring(0, 512);
    }

    public String externalForm() {
        return kind.name().toLowerCase(java.util.Locale.ROOT) + ":" + stableId;
    }
}
