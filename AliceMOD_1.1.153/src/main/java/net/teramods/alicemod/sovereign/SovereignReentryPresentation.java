package net.teramods.alicemod.sovereign;

/** Client presentation selected by the authoritative server for a same-save rebuild. */
public enum SovereignReentryPresentation {
    GENERIC(0, 0),
    PRINCESS(1, 3),
    SOVEREIGN_BLADE(2, 2);

    private final int networkId;
    private final int priority;

    SovereignReentryPresentation(int networkId, int priority) {
        this.networkId = networkId;
        this.priority = priority;
    }

    public int networkId() { return networkId; }
    public int priority() { return priority; }

    public static SovereignReentryPresentation fromNetworkId(int id) {
        for (SovereignReentryPresentation presentation : values()) {
            if (presentation.networkId == id) return presentation;
        }
        return GENERIC;
    }
}
