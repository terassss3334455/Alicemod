package net.teramods.alicemod.sovereign;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Health-free session protection bridge for The Trial Monolith callbacks.
 *
 * Trial Monolith wraps Player#getHealth() and asks EntityHelper.isSoulProtected().
 * Calling NamelessAegisProtection.isSessionProtected() from that callback can
 * re-enter Player#getHealth(), forming an unbounded call cycle. This bridge
 * intentionally reads only the chest equipment slot and Divine Aegis persistent
 * mode flag. It never asks for current/max health, invulnerability, or damage state.
 */
@Mod.EventBusSubscriber(modid = "alicemod", bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NamelessAegisTerminalGuard {
    private static final Set<UUID> ATTUNED_SESSIONS = ConcurrentHashMap.newKeySet();

    private NamelessAegisTerminalGuard() { }

    /**
     * Mirrors NamelessAegisProtection's session-attunement rule without traversing
     * any third-party health or invulnerability hooks.
     */
    public static boolean isSessionProtected(Entity entity) {
        if (!(entity instanceof Player player)) return false;

        final UUID playerId;
        try {
            playerId = player.getUUID();
            if (player.level().isClientSide) {
                return NamelessAegisProtection.isCurrentlyWearing(player)
                        || DivineAegisService.isActive(player);
            }
        } catch (RuntimeException | LinkageError notReady) {
            return false;
        }

        boolean active;
        try {
            active = NamelessAegisProtection.isCurrentlyWearing(player)
                    || DivineAegisService.isActive(player);
        } catch (RuntimeException | LinkageError unavailable) {
            return ATTUNED_SESSIONS.contains(playerId);
        }

        if (active) ATTUNED_SESSIONS.add(playerId);
        return active || ATTUNED_SESSIONS.contains(playerId);
    }

    /** Prime the cache while the armor or Divine Aegis is active, before any soul query. */
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event == null || event.phase != TickEvent.Phase.END || event.player == null
                || event.player.level().isClientSide) return;
        isSessionProtected(event.player);
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event != null && event.getEntity() != null) {
            ATTUNED_SESSIONS.remove(event.getEntity().getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        ATTUNED_SESSIONS.clear();
    }
}
