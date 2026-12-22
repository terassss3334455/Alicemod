package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.network.SovereignEntityRemovalPacket;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Client-side exact UUID/ID/version check for server-confirmed Sovereign removals. */
public final class SovereignEntityRemovalClient {
    private static final int MAX_VERSIONS = 4096;
    private static final Map<UUID, Long> LAST_APPLIED_VERSION = new LinkedHashMap<>(32, 0.75F, true);
    private static ClientPacketListener session;

    private SovereignEntityRemovalClient() { }

    public static void apply(SovereignEntityRemovalPacket packet) {
        if (packet == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        ClientPacketListener currentSession = minecraft.getConnection();
        if (level == null || currentSession == null
                || !level.dimension().location().toString().equals(packet.dimension())) return;

        Entity exact = level.getEntity(packet.entityId());
        if (exact == null || !exact.getUUID().equals(packet.entityUuid())) return;

        synchronized (LAST_APPLIED_VERSION) {
            if (session != currentSession) {
                LAST_APPLIED_VERSION.clear();
                session = currentSession;
            }
            Long previous = LAST_APPLIED_VERSION.get(packet.entityUuid());
            if (previous != null && packet.stateVersion() < previous) return;
            LAST_APPLIED_VERSION.put(packet.entityUuid(), packet.stateVersion());
            while (LAST_APPLIED_VERSION.size() > MAX_VERSIONS) {
                UUID eldest = LAST_APPLIED_VERSION.keySet().iterator().next();
                LAST_APPLIED_VERSION.remove(eldest);
            }
        }

        // Client-only visual/index cleanup. Server state remains authoritative.
        exact.remove(Entity.RemovalReason.DISCARDED);
    }
}
