package net.teramods.alicemod.sovereign;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * In-place recovery for terminal entity removals that remain in a vanilla entity index.
 *
 * This service deliberately does NOT disconnect the client, close a screen, stop/reopen
 * the IntegratedServer, move a player to another dimension, or teleport a player. It
 * schedules bounded server-thread reconciliation of exact pending entity instances.
 * The existing SovereignErasureService owns removal authorization and terminal-state
 * verification; this class only coalesces recovery requests per dimension.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignWorldInPlaceRecoveryService {
    private static final long RECONCILE_COOLDOWN_TICKS = 20L;
    private static final int MAX_LEVELS_PER_TICK = 2;
    private static final int MAX_TARGETS_PER_LEVEL_PULSE = 128;

    private static final Map<ResourceKey<Level>, Long> QUEUED = new HashMap<>();
    private static final Map<ResourceKey<Level>, Long> LAST_REQUEST_TICK = new HashMap<>();

    private SovereignWorldInPlaceRecoveryService() { }

    /**
     * Queues a targeted, in-place reconciliation for a dimension. Multiple requests
     * in the same short interval are coalesced; no player lifecycle operation is used.
     */
    public static void request(ServerLevel affectedLevel) {
        if (affectedLevel == null || affectedLevel.isClientSide || affectedLevel.getServer() == null) return;
        MinecraftServer server = affectedLevel.getServer();
        if (!server.isSameThread()) return;

        ResourceKey<Level> key = affectedLevel.dimension();
        long now = server.getTickCount();
        Long previous = LAST_REQUEST_TICK.get(key);
        if (previous != null && now - previous < RECONCILE_COOLDOWN_TICKS) return;

        LAST_REQUEST_TICK.put(key, now);
        QUEUED.putIfAbsent(key, now + 1L);
        AliceMOD.LOGGER.debug("[SOVEREIGN_IN_PLACE_RECOVERY] queued dimension={} dueTick={} (no disconnect/teleport)",
                key.location(), now + 1L);
    }

    /** Called from the established AliceMOD server-authority tick. */
    public static void tick(MinecraftServer server) {
        if (server == null || !server.isSameThread() || QUEUED.isEmpty()) return;

        long now = server.getTickCount();
        int processedLevels = 0;
        Iterator<Map.Entry<ResourceKey<Level>, Long>> iterator = QUEUED.entrySet().iterator();
        while (iterator.hasNext() && processedLevels < MAX_LEVELS_PER_TICK) {
            Map.Entry<ResourceKey<Level>, Long> entry = iterator.next();
            if (entry.getValue() > now) continue;

            ResourceKey<Level> key = entry.getKey();
            iterator.remove();
            ServerLevel level = server.getLevel(key);
            if (level == null) {
                AliceMOD.LOGGER.warn("[SOVEREIGN_IN_PLACE_RECOVERY] skipped unavailable dimension={}", key.location());
                continue;
            }

            int examined = SovereignErasureService.reconcilePendingInLevel(
                    level, MAX_TARGETS_PER_LEVEL_PULSE);
            processedLevels++;
            AliceMOD.LOGGER.info("[SOVEREIGN_IN_PLACE_RECOVERY] completed in-place pulse dimension={} examined={} tick={}",
                    key.location(), examined, now);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        if (event == null || event.getServer() == null) return;
        QUEUED.clear();
        LAST_REQUEST_TICK.clear();
    }
}
