package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Server-authoritative protection during the Nameless Princess arrival cinematic.
 * Only players inside the actual projection audience are protected from damage and
 * death events, and only for the exact remaining duration of the black-screen UI.
 * Existing invulnerability state is preserved and restored after the ritual.
 */
@Mod.EventBusSubscriber(modid = "alicemod", bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NamelessRitualProtection {
    /** 12 fade-in + 148 text-sequence + 60 fade-out = 220 ticks. */
    public static final long CINEMATIC_DURATION_TICKS = 220L;
    private static final String NBT_ACTIVE = "AliceMOD.NamelessRitualProtection";
    private static final String NBT_WAS_INVULNERABLE = "AliceMOD.NamelessRitualWasInvulnerable";

    private static final Map<UUID, RitualWindow> RITUALS = new HashMap<>();
    private static final Map<UUID, PlayerState> PROTECTED_PLAYERS = new HashMap<>();

    private static final double AUDIENCE_RADIUS_SQR = 256.0D * 256.0D;
    private record RitualWindow(ServerLevel level, long startedAt, double centerX, double centerZ) { }
    private record PlayerState(ServerPlayer player, boolean wasInvulnerable) { }

    private NamelessRitualProtection() { }

    /** Called once by the server-side princess tick controller, on the first observed tick. */
    public static void begin(ServerLevel level, UUID bossId, double centerX, double centerZ, long cinematicAge) {
        if (level == null || bossId == null || cinematicAge >= CINEMATIC_DURATION_TICKS) return;
        long startTime = level.getGameTime() - Math.max(0L, cinematicAge);
        RITUALS.putIfAbsent(bossId, new RitualWindow(level, startTime, centerX, centerZ));
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(centerX, player.getY(), centerZ) <= AUDIENCE_RADIUS_SQR) applyProtection(player);
        }
    }

    private static boolean isActiveFor(ServerPlayer player) {
        ServerLevel playerLevel = player.serverLevel();
        boolean active = false;
        Iterator<Map.Entry<UUID, RitualWindow>> iterator = RITUALS.entrySet().iterator();
        while (iterator.hasNext()) {
            RitualWindow window = iterator.next().getValue();
            long age = window.level().getGameTime() - window.startedAt();
            if (age >= CINEMATIC_DURATION_TICKS || age < 0L) {
                iterator.remove();
                continue;
            }
            if (window.level() == playerLevel
                    && player.distanceToSqr(window.centerX(), player.getY(), window.centerZ()) <= AUDIENCE_RADIUS_SQR) active = true;
        }
        return active;
    }

    private static void applyProtection(ServerPlayer player) {
        UUID id = player.getUUID();
        PlayerState current = PROTECTED_PLAYERS.get(id);
        if (current == null || current.player() != player) {
            // Handle reconnect/replacement safely without carrying the old Player object.
            if (current != null && current.player() != player && !current.wasInvulnerable()) {
                current.player().setInvulnerable(false);
            }
            boolean wasInvulnerable = player.isInvulnerable();
            current = new PlayerState(player, wasInvulnerable);
            PROTECTED_PLAYERS.put(id, current);
            player.getPersistentData().putBoolean(NBT_ACTIVE, true);
            player.getPersistentData().putBoolean(NBT_WAS_INVULNERABLE, wasInvulnerable);
        }
        player.setInvulnerable(true);
        if (player.getHealth() < 1.0F) player.setHealth(1.0F);
    }

    private static void restoreProtection(ServerPlayer player) {
        PlayerState previous = PROTECTED_PLAYERS.remove(player.getUUID());
        boolean hasSavedState = player.getPersistentData().getBoolean(NBT_ACTIVE);
        if (previous == null && !hasSavedState) return;
        boolean wasInvulnerable = previous != null && previous.player() == player
                ? previous.wasInvulnerable()
                : player.getPersistentData().getBoolean(NBT_WAS_INVULNERABLE);
        // Do not clear invulnerability that was already present before the cinematic.
        player.setInvulnerable(wasInvulnerable);
        player.getPersistentData().remove(NBT_ACTIVE);
        player.getPersistentData().remove(NBT_WAS_INVULNERABLE);
    }

    /** Used by damage/death hooks without exposing the internal ritual window map. */
    public static boolean shouldProtect(ServerPlayer player) {
        return player != null && isActiveFor(player);
    }

    private static boolean isRituallyProtected(LivingEntity entity) {
        return entity instanceof ServerPlayer player && shouldProtect(player);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        if (isActiveFor(player)) {
            applyProtection(player);
        } else {
            restoreProtection(player);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingAttack(LivingAttackEvent event) {
        if (isRituallyProtected(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingHurt(LivingHurtEvent event) {
        if (isRituallyProtected(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDamage(LivingDamageEvent event) {
        if (isRituallyProtected(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !isActiveFor(player)) return;
        event.setCanceled(true);
        if (player.getHealth() < 1.0F) player.setHealth(1.0F);
    }

    @SubscribeEvent
    public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) restoreProtection(player);
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) restoreProtection(player);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        for (PlayerState state : PROTECTED_PLAYERS.values()) {
            state.player().setInvulnerable(state.wasInvulnerable());
        }
        PROTECTED_PLAYERS.clear();
        RITUALS.clear();
    }
}
