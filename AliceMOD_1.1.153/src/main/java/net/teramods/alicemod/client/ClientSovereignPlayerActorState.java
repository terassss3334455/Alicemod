package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.teramods.alicemod.network.SovereignPlayerActorStatePacket;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Client-side cache for server-owned player state snapshots. The live player remains the rendered entity. */
public final class ClientSovereignPlayerActorState {
    private static final Map<UUID, SovereignPlayerActorStatePacket> STATES = new ConcurrentHashMap<>();
    private ClientSovereignPlayerActorState() { }

    public static void accept(SovereignPlayerActorStatePacket state) {
        if (state == null || state.playerId() == null || state.dimension() == null) return;
        if (!state.online()) {
            STATES.remove(state.playerId());
            ClientDivineAegisState.set(state.playerId(), false, 0);
            return;
        }
        SovereignPlayerActorStatePacket accepted = STATES.compute(state.playerId(),
                (id, old) -> old == null || state.logicalTick() >= old.logicalTick() ? state : old);
        // Actor snapshots are also a reliable fallback for the separate visual mode packet.
        // Preserve the selected skill already received from DivineAegisStatePacket and never
        // let an out-of-order old snapshot undo a newer mode transition.
        if (accepted != null && accepted.divineMode()) {
            ClientDivineAegisState.set(accepted.playerId(), true,
                    ClientDivineAegisState.selectedSkill(accepted.playerId()));
        } else if (accepted != null) {
            ClientDivineAegisState.set(accepted.playerId(), false, 0);
        }
    }

    public static SovereignPlayerActorStatePacket get(UUID playerId) {
        return playerId == null ? null : STATES.get(playerId);
    }

    public static Collection<SovereignPlayerActorStatePacket> snapshot() {
        return List.copyOf(STATES.values());
    }

    public static void clear() {
        STATES.clear();
    }

    /** Keep snapshots through short dimension/respawn transitions; clear only when leaving the world. */
    public static void pruneDisconnected() {
        if (Minecraft.getInstance().level == null) clear();
    }
}
