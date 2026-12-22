package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.util.PrincessProjectileEntity;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps only the Princess' own in-flight attack projectiles registered against foreign kill/discard paths. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class PrincessProjectileGuard {
    private static final int MAX_REPAIR_ATTEMPTS = 12;
    private static final Map<UUID, Tracked> TRACKED = new ConcurrentHashMap<>();
    private record Tracked(PrincessProjectileEntity projectile, ServerLevel level, int attempts, long lastAttempt) { }
    private PrincessProjectileGuard() { }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        TRACKED.clear();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event == null || !(event.getEntity() instanceof PrincessProjectileEntity projectile)
                || !(event.getLevel() instanceof ServerLevel level)) return;
        // This is a private AliceMOD combat carrier. A third-party generic projectile filter
        // must not cancel its creation before it can reach the collision code.
        if (event.isCanceled()) event.setCanceled(false);
        TRACKED.put(projectile.getUUID(), new Tracked(projectile, level, 0, level.getGameTime()));
    }

    public static void forget(PrincessProjectileEntity projectile) {
        if (projectile != null && NamelessAegisForeignJarGate.shouldBlockEntityMutation(
                projectile, "PrincessProjectileGuard.forget")) return;
        if (projectile != null) TRACKED.computeIfPresent(projectile.getUUID(),
                (id, tracked) -> tracked.projectile() == projectile ? null : tracked);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || TRACKED.isEmpty()) return;
        for (Map.Entry<UUID, Tracked> entry : TRACKED.entrySet()) {
            Tracked tracked = entry.getValue();
            PrincessProjectileEntity projectile = tracked.projectile();
            ServerLevel level = tracked.level();
            if (projectile == null || level == null || level.getServer() != event.getServer()
                    || projectile.isOwnRemovalAuthorized() || projectile.getLifetimeTicks() > 180) {
                TRACKED.remove(entry.getKey(), tracked);
                continue;
            }
            if (projectile.isRemoved()) {
                // KILLED/DISCARDED should already have been blocked. Any other removal is a
                // genuine lifecycle exit (chunk unload, dimension transfer, or world close).
                TRACKED.remove(entry.getKey(), tracked);
                continue;
            }
            Entity current = level.getEntity(entry.getKey());
            if (current == projectile) continue;
            if (current != null || !level.hasChunkAt(projectile.blockPosition())) {
                if (current != null) TRACKED.remove(entry.getKey(), tracked);
                continue;
            }
            if (tracked.attempts() >= MAX_REPAIR_ATTEMPTS || level.getGameTime() <= tracked.lastAttempt()) continue;
            boolean added = false;
            try { added = level.addFreshEntity(projectile); }
            catch (Throwable failure) {
                AliceMOD.LOGGER.debug("Princess projectile re-registration attempt failed for {}: {}",
                        entry.getKey(), failure.toString());
            }
            int attempts = tracked.attempts() + 1;
            if (!added && attempts >= MAX_REPAIR_ATTEMPTS) {
                TRACKED.remove(entry.getKey(), tracked);
                AliceMOD.LOGGER.warn("Princess projectile {} could not be re-registered after {} bounded attempts; check other-mod removal hooks",
                        entry.getKey(), MAX_REPAIR_ATTEMPTS);
                continue;
            }
            // EntityJoinLevelEvent fires synchronously on a successful add; update after it
            // so its initial tracker entry does not reset the bounded retry counter.
            TRACKED.put(entry.getKey(), new Tracked(projectile, level, attempts, level.getGameTime()));
        }
    }
}
