package net.teramods.alicemod.client;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Client-side visual replication only; the server remains authoritative for mode and skills. */
public final class ClientDivineAegisState {
    private record State(int selectedSkill) { }
    private static final Map<UUID, State> ACTIVE = new ConcurrentHashMap<>();

    private ClientDivineAegisState() { }

    public static void set(UUID playerId, boolean active, int selectedSkill) {
        if (playerId == null) return;
        if (active) ACTIVE.put(playerId, new State(Math.max(0, Math.min(3, selectedSkill))));
        else {
            ACTIVE.remove(playerId);
            AlicePlayerRenderProxy.remove(playerId);
        }
    }

    public static boolean isActive(UUID playerId) { return playerId != null && ACTIVE.containsKey(playerId); }
    public static int selectedSkill(UUID playerId) {
        State state = playerId == null ? null : ACTIVE.get(playerId);
        return state == null ? 0 : state.selectedSkill();
    }
    public static Set<UUID> activePlayers() { return Set.copyOf(ACTIVE.keySet()); }
    public static void clear() { ACTIVE.clear(); }
}
