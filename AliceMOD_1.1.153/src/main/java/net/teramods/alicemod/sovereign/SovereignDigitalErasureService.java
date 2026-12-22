package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.AliceVfxPacket;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.util.PrincessCombat;
import net.teramods.alicemod.uecs.UECS;
import net.teramods.alicemod.uecs.UecsEntityIntegrity;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Three-second server-authoritative disintegration state for one exact server target.
 * Target identity is pinned by UUID and numeric entity ID; no world-wide deletion scan occurs.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignDigitalErasureService {
    public static final int DURATION_TICKS = 60;
    private static final int PRINCESS_REENTRY_MIN_HANDOFF_TICKS = 2;
    private static final String NBT_ACTIVE = "AliceMOD.DigitalErasure.Active";
    private static final String NBT_STARTED = "AliceMOD.DigitalErasure.Started";
    private static final String NBT_OWNER = "AliceMOD.DigitalErasure.Owner";
    private static final String NBT_WAS_INVULNERABLE = "AliceMOD.DigitalErasure.WasInvulnerable";
    private static final String NBT_WAS_NO_AI = "AliceMOD.DigitalErasure.WasNoAi";
    private static final Map<UUID, Entry> ACTIVE = new ConcurrentHashMap<>();
    private static final java.util.Set<UUID> RETRY_DELEGATED = ConcurrentHashMap.newKeySet();

    private SovereignDigitalErasureService() { }
    private record Entry(UUID targetId, UUID ownerId, int entityId, long startedAt,
                         boolean wasInvulnerable, boolean wasNoAi, String dimension, Entity exactTargetRef,
                         SovereignReentryPresentation completionPresentation) { }

    public static boolean isActive(UUID targetId) { return targetId != null && ACTIVE.containsKey(targetId); }

    /** True while any exact-target sequence owned by the supplied Actor/player is unfinished. */
    public static boolean hasActiveForOwner(UUID ownerId) {
        if (ownerId == null) return false;
        for (Entry entry : ACTIVE.values()) {
            if (!ownerId.equals(entry.ownerId())) continue;
            Entity exact = entry.exactTargetRef();
            if (exact == null || exact.isRemoved() || UecsEntityIntegrity.isTerminalRemovalFlagged(exact)) continue;
            return true;
        }
        return false;
    }

    /** Tags an already-running exact target so the blade's direct mode joins its completion. */
    public static boolean markForWorldReentry(Entity exactTarget, SovereignReentryPresentation presentation) {
        if (exactTarget == null || presentation == null) return false;
        Entry current = ACTIVE.get(exactTarget.getUUID());
        if (current == null || current.exactTargetRef() != exactTarget) return false;
        if (current.completionPresentation() != null
                && current.completionPresentation().priority() >= presentation.priority()) {
            if (presentation == SovereignReentryPresentation.PRINCESS
                    && exactTarget.level() instanceof ServerLevel level) {
                requestPrincessCompletion(level, current.ownerId(), "princess-existing-digital-erasure",
                        remainingPresentationTicks(level, current.startedAt()));
            }
            if (UecsEntityIntegrity.isTerminalRemovalFlagged(exactTarget)
                    && exactTarget.level() instanceof ServerLevel level
                    && ACTIVE.remove(exactTarget.getUUID(), current)) {
                RETRY_DELEGATED.remove(exactTarget.getUUID());
                clearTags(exactTarget);
                SovereignPrincessDropPolicy.clearMarker(exactTarget);
                requestCompletionReentry(level, current);
            }
            return true;
        }
        Entry updated = new Entry(current.targetId(), current.ownerId(), current.entityId(), current.startedAt(),
                current.wasInvulnerable(), current.wasNoAi(), current.dimension(), current.exactTargetRef(), presentation);
        if (!ACTIVE.replace(exactTarget.getUUID(), current, updated)) return false;
        if (presentation == SovereignReentryPresentation.PRINCESS
                && exactTarget.level() instanceof ServerLevel level) {
            requestPrincessCompletion(level, current.ownerId(), "princess-existing-digital-erasure",
                    remainingPresentationTicks(level, current.startedAt()));
        }
        if (UecsEntityIntegrity.isTerminalRemovalFlagged(exactTarget)
                && exactTarget.level() instanceof ServerLevel level) {
            if (ACTIVE.remove(exactTarget.getUUID(), updated)) {
                RETRY_DELEGATED.remove(exactTarget.getUUID());
                clearTags(exactTarget);
                SovereignPrincessDropPolicy.clearMarker(exactTarget);
                AliceMOD.LOGGER.warn("[SOVEREIGN_DIGITAL_ERASURE] terminal target joined reconstruction immediately: uuid={} presentation={} indexed={}",
                        exactTarget.getUUID(), updated.completionPresentation(),
                        UecsEntityIntegrity.isExactObjectStillIndexed(exactTarget, level));
                requestCompletionReentry(level, updated);
            }
        }
        return true;
    }

    /** Exact object identity check used by the death-trigger event dispatch gate. */
    public static boolean isActiveTarget(Entity target) {
        if (target == null || target.level().isClientSide) return false;
        Entry entry = ACTIVE.get(target.getUUID());
        return entry != null && entry.exactTargetRef() == target;
    }

    public static boolean begin(ServerLevel level, Entity target, UUID ownerId, long waveCycle) {
        return begin(level, target, ownerId, waveCycle, null);
    }

    public static boolean beginForWorldReentry(ServerLevel level, Entity target, UUID ownerId,
                                               long waveCycle, SovereignReentryPresentation presentation) {
        return begin(level, target, ownerId, waveCycle,
                presentation == null ? SovereignReentryPresentation.SOVEREIGN_BLADE : presentation);
    }

    private static boolean begin(ServerLevel level, Entity target, UUID ownerId, long waveCycle,
                                 SovereignReentryPresentation completionPresentation) {
        if (level == null || target == null || ownerId == null || level.isClientSide || target.level() != level) return false;
        boolean princessRequest = completionPresentation == SovereignReentryPresentation.PRINCESS;
        Entry alreadyActive = ACTIVE.get(target.getUUID());
        if (target.isRemoved()
                // A single isAlive()/death flag is not authoritative. A dead-looking object
                // that is still registered and not removed remains eligible for exact-target
                // finalization; the attestation layer records contradictory HP/death signals.
                || PrincessCombat.isFriendlyActor(ownerId, target)
                || NamelessAegisProtection.isDeathProtected(target)
                || (target instanceof net.minecraft.server.level.ServerPlayer player
                    && NamelessRitualProtection.shouldProtect(player))
                || alreadyActive != null) {
            if (princessRequest) {
                int remaining = alreadyActive == null ? PRINCESS_REENTRY_MIN_HANDOFF_TICKS
                        : remainingPresentationTicks(level, alreadyActive.startedAt());
                requestPrincessCompletion(level, ownerId, "princess-digital-erasure-attempt-rejected", remaining);
            }
            return false;
        }
        if (SovereignErasureService.isPending(target.getUUID())) {
            if (princessRequest) requestPrincessCompletion(level, ownerId,
                    "princess-existing-terminal-transaction", PRINCESS_REENTRY_MIN_HANDOFF_TICKS);
            return false;
        }

        // Stamp before the 60-tick presentation begins. If another manager reconstructs
        // this same individual during the effect, copied entity NBT carries the same token.
        // New spawn-egg instances have fresh UUIDs and no token, so they remain allowed.
        if (!(target instanceof Player)) SovereignAggressiveIsolation.prepareIdentity(target);

        boolean wasInvulnerable = target.isInvulnerable();
        boolean wasNoAi = target instanceof Mob mob && mob.isNoAi();
        long startedAt = level.getGameTime();
        Entry entry = new Entry(target.getUUID(), ownerId, target.getId(), startedAt,
                wasInvulnerable, wasNoAi, level.dimension().location().toString(), target,
                completionPresentation);
        if (ACTIVE.putIfAbsent(target.getUUID(), entry) != null) {
            if (princessRequest) requestPrincessCompletion(level, ownerId,
                    "princess-digital-erasure-coalesced", PRINCESS_REENTRY_MIN_HANDOFF_TICKS);
            return false;
        }
        if (princessRequest) SovereignWorldReentryService.request(level,
                SovereignReentryPresentation.PRINCESS, ownerId,
                "princess-digital-erasure-attempt", DURATION_TICKS + 2);

        var data = target.getPersistentData();
        data.putBoolean(NBT_ACTIVE, true);
        data.putLong(NBT_STARTED, startedAt);
        // The target is now committed to the erasure sequence: close the external
        // respawn/reconstruction window for this exact identity while the visual
        // disintegration is running, not only after the 60-tick animation ends.
        String identityToken = SovereignAggressiveIsolation.prepareIdentity(target);
        SovereignAggressiveIsolation.sealAndPurge(level, target, identityToken);
        data.putUUID(NBT_OWNER, ownerId);
        data.putBoolean(NBT_WAS_INVULNERABLE, wasInvulnerable);
        data.putBoolean(NBT_WAS_NO_AI, wasNoAi);
        target.setInvulnerable(true);
        if (target instanceof Mob mob) {
            mob.setNoAi(true);
            mob.setTarget(null);
        }
        target.setDeltaMovement(Vec3.ZERO);
        target.hurtMarked = true;

        Vec3 position = target.position();
        NetworkHandler.sendVfx(level, position, 180.0D,
                new AliceVfxPacket(10, position.x, position.y, position.z,
                        0.0D, 0.0D, 0.0D, MthSafe.width(target), MthSafe.height(target), target.getId()));
        return true;
    }

    /** Autonomous server tick keeps active 3-second effects alive even if the Princess is archived mid-effect. */
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ACTIVE.isEmpty()) return;
        // Resolve the target dimension directly for each active target. The former nested
        // dimensions x targets loop repeated the whole ACTIVE map once per dimension.
        for (Map.Entry<UUID, Entry> mapEntry : ACTIVE.entrySet()) {
            Entry entry = mapEntry.getValue();
            ResourceLocation location = ResourceLocation.tryParse(entry.dimension());
            if (location == null) { ACTIVE.remove(mapEntry.getKey(), entry); RETRY_DELEGATED.remove(mapEntry.getKey()); continue; }
            ServerLevel level = event.getServer().getLevel(ResourceKey.create(Registries.DIMENSION, location));
            if (level != null) tick(level, entry);
        }
    }

    /** Only one exact target already registered by a shockwave or the sovereign blade is processed. */
    private static void tick(ServerLevel level, Entry entry) {
            Entity target = level.getEntity(entry.targetId());
            if (target == null) {
                // Use the original object only for read-only proof. This never force-loads
                // a chunk and cannot mistake a same-UUID replacement for the original.
                Entity exact = entry.exactTargetRef();
                if (exact != null && UecsEntityIntegrity.confirmsTerminalRemoval(exact, level)) {
                    ACTIVE.remove(entry.targetId(), entry);
                    RETRY_DELEGATED.remove(entry.targetId());
                    if (!(exact instanceof Player)) {
                        String identityToken = SovereignAggressiveIsolation.prepareIdentity(exact);
                        SovereignAggressiveIsolation.sealAndPurge(level, exact, identityToken);
                    }
                    UECS.observeDigitalErasureResult(exact, entry.ownerId(), true, true,
                            entry.dimension(), level.getGameTime());
                    requestCompletionReentry(level, entry);
                    return;
                }
                if (level.getGameTime() - entry.startedAt() > DURATION_TICKS + 200L
                        && ACTIVE.remove(entry.targetId(), entry)) {
                    RETRY_DELEGATED.remove(entry.targetId());
                    SovereignPrincessDropPolicy.clearMarker(exact);
                    UECS.observeDigitalErasureRetryFailure(entry.targetId(), entry.ownerId(), entry.dimension(),
                            level.getGameTime(), "target absent after animation timeout; "
                                    + (exact == null ? "exact object reference unavailable"
                                    : UecsEntityIntegrity.snapshot(exact, level)));
                    requestCompletionReentry(level, entry);
                }
                return;
            }
            if (target.isRemoved() || target.getId() != entry.entityId()) {
                // Removal/unload is not equivalent to a successful terminal result.
                ACTIVE.remove(entry.targetId(), entry);
                RETRY_DELEGATED.remove(entry.targetId());
                SovereignPrincessDropPolicy.clearMarker(entry.exactTargetRef());
                SovereignPrincessDropPolicy.clearMarker(target);
                UECS.observeDigitalErasureRetryFailure(entry.targetId(), entry.ownerId(), entry.dimension(),
                        level.getGameTime(), "target identity changed or was removed before finalization; "
                                + UecsEntityIntegrity.snapshot(entry.exactTargetRef(), level));
                Entity exact = entry.exactTargetRef();
                if (exact != null && !(exact instanceof Player)
                        && UecsEntityIntegrity.isTerminalRemovalFlagged(exact)) {
                    requestCompletionReentry(level, entry);
                }
                return;
            }
            long age = level.getGameTime() - entry.startedAt();
            if (age < DURATION_TICKS) {
                target.setInvulnerable(true);
                if (target instanceof Mob mob) {
                    mob.setNoAi(true);
                    mob.setTarget(null);
                }
                target.setDeltaMovement(Vec3.ZERO);
                target.hurtMarked = true;
                return;
            }

            // Keep the exact-instance entry active while finalization/retries run. This pins
            // the original object identity so a later same-instance re-add cannot be mistaken
            // for a fresh target while generic identity cleanup is still in progress.
            if (RETRY_DELEGATED.contains(entry.targetId())) {
                if (SovereignErasureService.isPending(entry.targetId())) {
                    if (UecsEntityIntegrity.isTerminalRemovalFlagged(target)) {
                        // The exact target is already committed to terminal removal. A stale
                        // EntityLookup/UUID index is precisely what the same-save world rebuild
                        // replaces; waiting for per-index retries here would deadlock the UI.
                        if (ACTIVE.remove(entry.targetId(), entry)) {
                            RETRY_DELEGATED.remove(entry.targetId());
                            clearTags(target);
                            SovereignPrincessDropPolicy.clearMarker(target);
                            requestCompletionReentry(level, entry);
                        }
                        return;
                    }
                    return;
                }
                // The bounded retry service has finished without terminal confirmation.
                RETRY_DELEGATED.remove(entry.targetId());
                ACTIVE.remove(entry.targetId(), entry);
                restoreState(target, entry.wasInvulnerable(), entry.wasNoAi());
                SovereignPrincessDropPolicy.clearMarker(target);
                UECS.observeDigitalErasureRetryFailure(entry.targetId(), entry.ownerId(), entry.dimension(),
                        level.getGameTime(), "exact-instance retry window released after terminal retry budget was exhausted");
                requestCompletionReentry(level, entry);
                return;
            }
            if (SovereignErasureService.isPending(entry.targetId())) {
                RETRY_DELEGATED.add(entry.targetId());
                return;
            }
            target.setInvulnerable(false);
            if (target instanceof Mob mob) mob.setNoAi(entry.wasNoAi());
            clearTags(target);
            boolean complete = false;
            try {
                complete = SovereignErasureService.eraseEntity(target, entry.ownerId());
            } catch (Throwable failure) {
                UECS.observeDigitalErasureRetryFailure(entry.targetId(), entry.ownerId(), entry.dimension(),
                        level.getGameTime(), "terminal erasure threw while exact-instance finalization: " + failure);
            }
            boolean worldRemoved = UecsEntityIntegrity.confirmsTerminalRemoval(target, level);
            if (complete || worldRemoved) {
                // Release only after the exact target is confirmed terminal.
                ACTIVE.remove(entry.targetId(), entry);
                RETRY_DELEGATED.remove(entry.targetId());
                requestCompletionReentry(level, entry);
            } else if (SovereignErasureService.isPending(entry.targetId())) {
                // Keep the per-instance event gate while the bounded terminal retry service runs.
                RETRY_DELEGATED.add(entry.targetId());
            } else {
                // The exact-target attempt has reached its bounded terminal outcome. A
                // same-save rebuild is the recovery boundary for Princess-owned work;
                // do not leave a finished erasure silently half-applied.
                ACTIVE.remove(entry.targetId(), entry);
                restoreState(target, entry.wasInvulnerable(), entry.wasNoAi());
                SovereignPrincessDropPolicy.clearMarker(target);
                requestCompletionReentry(level, entry);
            }
            UECS.observeDigitalErasureResult(target, entry.ownerId(), complete,
                    worldRemoved, level.dimension().location().toString(), level.getGameTime());
    }

    private static void requestCompletionReentry(ServerLevel level, Entry entry) {
        if (level == null || entry == null || entry.completionPresentation() == null
                || (entry.exactTargetRef() instanceof Player
                    && entry.completionPresentation() != SovereignReentryPresentation.PRINCESS)) return;
        if (entry.completionPresentation() == SovereignReentryPresentation.PRINCESS) {
            requestPrincessCompletion(level, entry.ownerId(), "princess-digital-erasure-finished",
                    PRINCESS_REENTRY_MIN_HANDOFF_TICKS);
        } else {
            SovereignWorldReentryService.request(level, entry.completionPresentation(), entry.ownerId(),
                    "sovereign-blade-direct-target-complete");
        }
    }

    private static int remainingPresentationTicks(ServerLevel level, long startedAt) {
        long elapsed = Math.max(0L, level.getGameTime() - startedAt);
        return (int)Math.max(PRINCESS_REENTRY_MIN_HANDOFF_TICKS, DURATION_TICKS - elapsed);
    }

    private static void requestPrincessCompletion(ServerLevel level, UUID ownerId,
                                                  String reason, int delayTicks) {
        SovereignWorldReentryService.requestPrincessCompletion(level, ownerId, reason, delayTicks);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            for (Entry entry : ACTIVE.values()) {
                if (!entry.dimension().equals(level.dimension().location().toString())) continue;
                Entity entity = level.getEntity(entry.targetId());
                if (entity != null) {
                    restoreState(entity, entry.wasInvulnerable(), entry.wasNoAi());
                    clearTags(entity);
                    SovereignPrincessDropPolicy.clearMarker(entity);
                }
            }
        }
        ACTIVE.clear();
        RETRY_DELEGATED.clear();
    }

    private static void clearTags(Entity target) {
        var data = target.getPersistentData();
        data.remove(NBT_ACTIVE); data.remove(NBT_STARTED); data.remove(NBT_OWNER);
        data.remove(NBT_WAS_INVULNERABLE); data.remove(NBT_WAS_NO_AI);
    }

    private static void restoreState(Entity target, boolean invulnerable, boolean noAi) {
        target.setInvulnerable(invulnerable);
        if (target instanceof Mob mob) mob.setNoAi(noAi);
    }

    private static final class MthSafe {
        static float width(Entity entity) { return Math.max(0.2F, Math.min(128.0F, entity.getBbWidth())); }
        static float height(Entity entity) { return Math.max(0.4F, Math.min(128.0F, entity.getBbHeight())); }
    }
}
