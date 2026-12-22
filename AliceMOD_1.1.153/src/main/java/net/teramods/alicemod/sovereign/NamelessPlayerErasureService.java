package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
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
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.NetworkHandler;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Server-authoritative five-second player erasure sequence used by the Nameless Princess. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NamelessPlayerErasureService {
    public static final int DURATION_TICKS = 100;
    private static final int RETRY_INTERVAL_TICKS = 5;
    private static final int MAX_TERMINAL_ATTEMPTS = 12;
    private static volatile String lastResolution = "idle";
    private static final Map<UUID, Entry> ACTIVE = new ConcurrentHashMap<>();
    /** Prevent repeated AI/query callbacks from restarting the same already-pending player cue. */
    private static final Map<UUID, Long> PENDING_CUE_TICKS = new ConcurrentHashMap<>();
    private static final ThreadLocal<Boolean> INTERNAL_MUTATION = ThreadLocal.withInitial(() -> false);

    private static final class Entry {
        final ServerPlayer player;
        final UUID ownerId;
        final UUID attackId;
        final long startedAt;
        final boolean wasInvulnerable;
        volatile boolean terminalStarted;
        volatile boolean terminalEffectsPlayed;
        volatile long nextAttemptAt;
        volatile int terminalAttempts;
        volatile SovereignErasureService.PlayerDeathAttempt lastAttempt = SovereignErasureService.PlayerDeathAttempt.INVALID_CONTEXT;

        Entry(ServerPlayer player, UUID ownerId, UUID attackId, long startedAt, boolean wasInvulnerable) {
            this.player = player;
            this.ownerId = ownerId;
            this.attackId = attackId;
            this.startedAt = startedAt;
            this.wasInvulnerable = wasInvulnerable;
        }
    }

    private NamelessPlayerErasureService() { }

    /** Compact status for the existing /alicemod_aegis diagnostic command. */
    public static String statusLine() {
        return "Princess player erasure=" + lastResolution + ", activeTargets=" + ACTIVE.size();
    }

    /** True while a Princess-owned player sequence is still active for this Actor. */
    public static boolean hasActiveForOwner(UUID ownerId) {
        if (ownerId == null) return false;
        for (Entry entry : ACTIVE.values()) {
            if (ownerId.equals(entry.ownerId)) return true;
        }
        return false;
    }

    public static boolean begin(ServerPlayer player, UUID ownerId) {
        if (player == null || ownerId == null || player.level().isClientSide) return false;
        UUID id = player.getUUID();
        long now = player.serverLevel().getGameTime();
        Entry existing = ACTIVE.get(id);
        boolean ritualProtected = NamelessRitualProtection.shouldProtect(player);
        if (!player.isAlive() || player.isSpectator() || ritualProtected) {
            // A protected/rejected Player must not hold the reconstruction screen. This is
            // a bounded handoff only; it does not relax any AEGIS/ritual death protection.
            requestPrincessReentry(player, ownerId, "princess-player-erasure-rejected", 2);
            if (player.isSpectator()) lastResolution = "rejected:spectator";
            else if (ritualProtected) lastResolution = "rejected:ritual-protected";
            return false;
        }
        // A duplicate strike joins the existing lifecycle and preserves only its remaining
        // presentation window. The world transition never waits for LivingDeathEvent/logout.
        if (existing != null && existing.player == player) {
            requestPrincessReentry(player, existing.ownerId,
                    "princess-player-erasure-joined", remainingPresentationTicks(player, existing.startedAt));
            return true;
        }
        // Another terminal-erasure path may have committed the Player first. Attach a brief
        // Princess cue and leave the original authoritative player lifecycle untouched.
        if (SovereignErasureService.isPending(id)) {
            Long previousCue = PENDING_CUE_TICKS.get(id);
            if (previousCue == null || now - previousCue >= DURATION_TICKS) {
                PENDING_CUE_TICKS.put(id, now);
                NetworkHandler.sendPrincessPlayerErasure(player, UUID.randomUUID(), DURATION_TICKS);
            }
            requestPrincessReentry(player, ownerId, "princess-player-existing-terminal-transaction", 2);
            return true;
        }
        Entry entry = new Entry(player, ownerId, UUID.randomUUID(), now, player.isInvulnerable());
        if (ACTIVE.putIfAbsent(id, entry) != null) {
            Entry joined = ACTIVE.get(id);
            int remaining = joined == null ? 2 : remainingPresentationTicks(player, joined.startedAt);
            requestPrincessReentry(player, ownerId, "princess-player-erasure-coalesced", remaining);
            return false;
        }
        lastResolution = "sequencing:" + id
                + ":aegisSession=" + NamelessAegisProtection.isSessionProtected(player)
                + ":ritualProtected=" + NamelessRitualProtection.shouldProtect(player)
                + ":gauge=" + SovereignAegisGaugeService.getGauge(player);
        runInternalMutation(() -> {
            player.setInvulnerable(true);
            player.setDeltaMovement(Vec3.ZERO);
        });
        player.hurtMarked = true;
        NetworkHandler.sendPrincessPlayerErasure(player, entry.attackId, DURATION_TICKS);
        player.serverLevel().playSound(null, player.blockPosition(), AliceMOD.PRINCESS_ERASURE.get(),
                net.minecraft.sounds.SoundSource.HOSTILE, 2.0F, 0.62F);
        SovereignWorldReentryService.request(player.serverLevel(), SovereignReentryPresentation.PRINCESS,
                ownerId, "princess-player-erasure-attempt", DURATION_TICKS + 2);
        return true;
    }

    private static int remainingPresentationTicks(ServerPlayer player, long startedAt) {
        long elapsed = Math.max(0L, player.serverLevel().getGameTime() - startedAt);
        return (int)Math.max(2L, DURATION_TICKS - elapsed);
    }

    private static void requestPrincessReentry(ServerPlayer player, UUID ownerId, String reason, int delayTicks) {
        SovereignWorldReentryService.requestPrincessCompletion(player.serverLevel(), ownerId, reason, delayTicks);
    }

    /** True while the exact player is in the five-second pre-terminal/commit window. */
    public static boolean isSequencing(Entity entity) {
        if (!(entity instanceof Player player)) return false;
        Entry entry = ACTIVE.get(player.getUUID());
        return entry != null && entry.player == player
                && !SovereignPriorityController.isFinalizing(player);
    }

    /**
     * True only inside the exact Princess-owned terminal hit for the same ServerPlayer
     * whose visual erasure sequence is active. Aegis may yield its death veto only here.
     */
    public static boolean isAuthorizedPrincessFinalizing(Entity entity) {
        if (!(entity instanceof ServerPlayer player)) return false;
        Entry entry = ACTIVE.get(player.getUUID());
        return entry != null && entry.player == player && entry.terminalStarted
                && SovereignPriorityController.isOwnedAbilityAttack(player)
                && SovereignPriorityController.isFinalizing(player);
    }

    /** Shared ingress decision for Mixin guards on direct player mutation methods. */
    public static boolean shouldBlockExternalMutation(Entity entity) {
        return !INTERNAL_MUTATION.get() && isSequencing(entity);
    }

    private static void runInternalMutation(Runnable action) {
        boolean previous = INTERNAL_MUTATION.get();
        INTERNAL_MUTATION.set(true);
        try { action.run(); }
        finally {
            if (previous) INTERNAL_MUTATION.set(true);
            else INTERNAL_MUTATION.remove();
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onIncomingAttack(LivingAttackEvent event) {
        if (event != null && isSequencing(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onIncomingHurt(LivingHurtEvent event) {
        if (event != null && isSequencing(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onIncomingDamage(LivingDamageEvent event) {
        if (event != null && isSequencing(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onDeathAttempt(LivingDeathEvent event) {
        if (event != null && isSequencing(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        Entry entry = ACTIVE.get(player.getUUID());
        if (entry == null || entry.player != player) return;
        if (!player.isAlive() || player.isDeadOrDying()) {
            // Death may have been committed by another accepted path during the sequence.
            // Preserve that fact before the Aegis watchdog gets another chance to restore it.
            NamelessAegisProtection.markPrincessTerminationCommitted(player);
            lastResolution = "death-observed-before-terminal-retry:health=" + player.getHealth()
                    + ":aegisSession=" + NamelessAegisProtection.isSessionProtected(player)
                    + ":ritual=" + NamelessRitualProtection.shouldProtect(player);
            // Re-entry was already requested at player-erasure ingress. This callback
            // records the player lifecycle result only; it neither gates nor delays it.
            ACTIVE.remove(player.getUUID(), entry);
            return;
        }

        long now = player.serverLevel().getGameTime();
        long age = Math.max(0L, now - entry.startedAt);
        if (age < DURATION_TICKS) {
            runInternalMutation(() -> {
                player.setInvulnerable(true);
                player.setDeltaMovement(Vec3.ZERO);
            });
            player.hurtMarked = true;
            return;
        }

        // After the whiteout, switch to the normal ServerPlayer death pipeline. Keep the
        // exact-player event gate active until death is confirmed; only our scoped finalizer
        // is allowed through it. This prevents other mods from interrupting the commit window.
        if (!entry.terminalStarted) {
            entry.terminalStarted = true;
            entry.nextAttemptAt = now;
            if (!entry.terminalEffectsPlayed) {
                entry.terminalEffectsPlayed = true;
                var level = player.serverLevel();
                var pos = player.position().add(0.0D, player.getBbHeight() * 0.5D, 0.0D);
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.FLASH,
                        pos.x, pos.y, pos.z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.REVERSE_PORTAL,
                        pos.x, pos.y, pos.z, 96, 1.0D, 1.2D, 1.0D, 0.12D);
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,
                        pos.x, pos.y, pos.z, 48, 0.8D, 0.9D, 0.8D, 0.08D);
                level.playSound(null, player.blockPosition(),
                        net.minecraft.sounds.SoundEvents.WARDEN_SONIC_BOOM,
                        net.minecraft.sounds.SoundSource.HOSTILE, 2.2F, 0.58F);
                level.playSound(null, player.blockPosition(),
                        net.minecraft.sounds.SoundEvents.LIGHTNING_BOLT_THUNDER,
                        net.minecraft.sounds.SoundSource.HOSTILE, 1.6F, 0.72F);
            }
        }
        if (NamelessRitualProtection.shouldProtect(player)) {
            abort(entry, "ritual-protection-activated-during-sequence", false);
            return;
        }
        runInternalMutation(() -> {
            player.setInvulnerable(false);
            player.setDeltaMovement(Vec3.ZERO);
        });
        player.invulnerableTime = 0;
        if (SovereignErasureService.isPending(player.getUUID()) || now < entry.nextAttemptAt) return;
        if (entry.terminalAttempts >= MAX_TERMINAL_ATTEMPTS) {
            abort(entry, "terminal-attempt-limit-reached-last=" + entry.lastAttempt, true);
            return;
        }

        entry.nextAttemptAt = now + RETRY_INTERVAL_TICKS;
        entry.terminalAttempts++;
        try {
            entry.lastAttempt = SovereignErasureService.erasePlayerDeathOnly(player, entry.ownerId);
        } catch (Throwable failure) {
            entry.lastAttempt = SovereignErasureService.PlayerDeathAttempt.HURT_EXCEPTION;
            AliceMOD.LOGGER.error("[PRINCESS_PLAYER_ERASURE] terminal attempt threw: player={} attempt={}/{}",
                    player.getUUID(), entry.terminalAttempts, MAX_TERMINAL_ATTEMPTS, failure);
        }
        lastResolution = entry.lastAttempt.name().toLowerCase(java.util.Locale.ROOT)
                + ":attempt=" + entry.terminalAttempts + "/" + MAX_TERMINAL_ATTEMPTS;
        if (entry.lastAttempt == SovereignErasureService.PlayerDeathAttempt.DEATH_STARTED
                || entry.lastAttempt == SovereignErasureService.PlayerDeathAttempt.ALREADY_DYING
                || !player.isAlive() || player.isDeadOrDying()) {
            // Aegis' normal watchdog would otherwise revive/heal an attuned player on the
            // next server tick. This short-lived commit marker permits only the already-
            // observed Princess death lifecycle until respawn/logout/server replacement.
            NamelessAegisProtection.markPrincessTerminationCommitted(player);
            lastResolution += ":health=" + player.getHealth()
                    + ":creative=" + player.isCreative()
                    + ":aegisSession=" + NamelessAegisProtection.isSessionProtected(player)
                    + ":aegisDeathVeto=" + NamelessAegisProtection.isDeathProtected(player)
                    + ":ritual=" + NamelessRitualProtection.shouldProtect(player);
            // Re-entry was already requested at player-erasure ingress. This callback
            // records the player lifecycle result only; it neither gates nor delays it.
            ACTIVE.remove(player.getUUID(), entry);
            return;
        }
        if (entry.lastAttempt == SovereignErasureService.PlayerDeathAttempt.PROTECTED_AEGIS
                || entry.lastAttempt == SovereignErasureService.PlayerDeathAttempt.PROTECTED_RITUAL) {
            abort(entry, entry.lastAttempt.name().toLowerCase(java.util.Locale.ROOT), false);
            return;
        }
        lastResolution += ":health=" + player.getHealth()
                + ":creative=" + player.isCreative()
                + ":invulnerable=" + player.isInvulnerable()
                + ":aegisSession=" + NamelessAegisProtection.isSessionProtected(player)
                + ":aegisDeathVeto=" + NamelessAegisProtection.isDeathProtected(player)
                + ":ritual=" + NamelessRitualProtection.shouldProtect(player);
        if (entry.terminalAttempts >= MAX_TERMINAL_ATTEMPTS) {
            abort(entry, "terminal-attempt-limit-reached-last=" + entry.lastAttempt, true);
        }
    }

    private static void abort(Entry entry, String reason, boolean warning) {
        if (entry == null || entry.player == null || !ACTIVE.remove(entry.player.getUUID(), entry)) return;
        ServerPlayer player = entry.player;
        if (player.isAlive()) runInternalMutation(() -> player.setInvulnerable(entry.wasInvulnerable));
        lastResolution = "aborted:" + reason;
        if (warning) {
            AliceMOD.LOGGER.warn("[PRINCESS_PLAYER_ERASURE] sequence stopped without a confirmed player death: player={} owner={} attack={} attempts={} lastOutcome={} reason={} health={} creative={} invulnerable={} aegisProtected={} ritualProtected={}",
                    player.getUUID(), entry.ownerId, entry.attackId, entry.terminalAttempts, entry.lastAttempt, reason,
                    player.getHealth(), player.isCreative(), player.isInvulnerable(),
                    NamelessAegisProtection.isDeathProtected(player), NamelessRitualProtection.shouldProtect(player));
        } else {
            AliceMOD.LOGGER.info("[PRINCESS_PLAYER_ERASURE] sequence safely aborted: player={} attack={} reason={}",
                    player.getUUID(), entry.attackId, reason);
        }
    }


    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Entry entry = ACTIVE.remove(player.getUUID());
        PENDING_CUE_TICKS.remove(player.getUUID());
        NamelessAegisProtection.clearPrincessTerminationCommitted(player);
        if (entry != null && player.isAlive()) runInternalMutation(() -> player.setInvulnerable(entry.wasInvulnerable));
    }

    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ACTIVE.remove(player.getUUID());
        PENDING_CUE_TICKS.remove(player.getUUID());
        NamelessAegisProtection.clearPrincessTerminationCommitted(player);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        for (Entry entry : ACTIVE.values()) {
            if (entry.player != null && entry.player.isAlive())
                runInternalMutation(() -> entry.player.setInvulnerable(entry.wasInvulnerable));
        }
        ACTIVE.clear();
        PENDING_CUE_TICKS.clear();
        NamelessAegisProtection.clearAllPrincessTerminationCommits();
        lastResolution = "server-stopped";
    }
}
