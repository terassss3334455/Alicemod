package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.network.SovereignEntityRemovalPacket;

/** Versioned, exact-instance client synchronization for terminal Sovereign removals. */
public final class SovereignErasureClientSync {
    private SovereignErasureClientSync() { }

    public static int broadcastRemoval(Entity target, ServerLevel level) {
        return broadcastRemoval(target, level, null);
    }

    /** Sends UUID, entity ID, dimension, monotonic state version and Attack ID to each client. */
    public static int broadcastRemoval(Entity target, ServerLevel level, java.util.UUID attackId) {
        if (target == null || level == null || target instanceof Player || target.level() != level
                || level.getServer() == null || !level.getServer().isSameThread()) return 0;
        Entity.RemovalReason reason = target.getRemovalReason();
        if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED) return 0;

        Entity currentIdOwner = level.getEntity(target.getId());
        Entity currentUuidOwner = level.getEntity(target.getUUID());
        if ((currentIdOwner != null && currentIdOwner != target)
                || (currentUuidOwner != null && currentUuidOwner != target)) {
            AliceMOD.LOGGER.debug("[SOVEREIGN_ERASURE_SYNC] skip removal sync because the server index was rebound: oldUuid={} id={}",
                    target.getUUID(), target.getId());
            return 0;
        }
        if (!NetworkHandler.isRegistered()) return 0;

        long stateVersion = SovereignEntityStateRegistry.versionOf(level, target);
        SovereignEntityRemovalPacket packet = new SovereignEntityRemovalPacket(target.getId(), target.getUUID(),
                level.dimension().location().toString(), stateVersion, attackId);
        int sent = 0;
        for (ServerPlayer player : level.players()) {
            try {
                NetworkHandler.CHANNEL.send(net.minecraftforge.network.PacketDistributor.PLAYER.with(() -> player), packet);
                sent++;
            } catch (Throwable failure) {
                AliceMOD.LOGGER.debug("[SOVEREIGN_ERASURE_SYNC] versioned removal sync failed for player {} / entity {}: {}",
                        player.getUUID(), target.getUUID(), failure.getClass().getSimpleName());
            }
        }
        return sent;
    }
}
