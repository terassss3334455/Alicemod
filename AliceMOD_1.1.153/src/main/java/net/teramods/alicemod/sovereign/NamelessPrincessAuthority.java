package net.teramods.alicemod.sovereign;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.NamelessPrincessEntity;
import net.teramods.alicemod.entity.PrincessBlockShardEntity;
import net.teramods.alicemod.entity.ReconstructedKinEntity;
import net.teramods.alicemod.particle.AliceParticleTypes;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.util.PrincessCombat;
import net.teramods.alicemod.util.PrincessProjectileEntity;
import net.teramods.alicemod.item.NamelessSovereignBladeItem;
import net.minecraft.world.item.ItemStack;
import software.bernie.geckolib.animatable.GeoEntity;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.joml.Vector3f;
import net.teramods.alicemod.sovereign.actor.SovereignActorRuntime;
import net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate;
import net.teramods.alicemod.sovereign.bridge.AliceWorldBridge;
import net.teramods.alicemod.sovereign.bridge.AliceResilienceManager;
import net.teramods.alicemod.sovereign.actor.SovereignActorRuntime.Presence;
import net.teramods.alicemod.sovereign.actor.SovereignActorRuntime.Snapshot;
import net.teramods.alicemod.uecs.UECS;

/**
 * AliceMOD's independent Actor authority for the Nameless Princess.
 *
 * The Actor is a record in PrincessPresenceSavedData, not a Minecraft Entity,
 * Mob, LivingEntity, Player, or capability. It has no HP, no damage receiver,
 * no death state and no Entity removal lifecycle. The only visible object is a
 * client-local GeckoLib render carrier fed by NAMELESS_PRINCESS_MODEL particles.
 * The server alone samples targets, moves the Actor, changes terrain and commits
 * the Princess' attacks.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NamelessPrincessAuthority {
    public static final int ACTION_IDLE = 0;
    public static final int ACTION_RIFT_CHARGE = 1;
    public static final int ACTION_RIFT_BEAM = 2;
    public static final int ACTION_VOID_FALL = 3;
    public static final int ACTION_ELEMENTAL_CIRCLES = 4;
    public static final int ACTION_DANMAKU = 5;
    public static final int ACTION_METEOR = 6;
    public static final int ACTION_TELEPORT = 7;
    public static final int ACTION_RECONSTRUCTION = 8;
    public static final int ACTION_VOID_CASCADE = 9;
    public static final int ACTION_GRAVITY_WELL = 10;
    public static final int ACTION_NULL_LATTICE = 11;
    public static final int BEAM_CHARGE_TICKS = 54;
    public static final int BEAM_DURATION_TICKS = 200;
    public static final double BEAM_RANGE = 220.0D;
    private static final int MAX_ALLIES = 12;
    private static final int MAX_PROJECTILES = 42;
    private static final int MAX_SAVED_BLOCKS_PER_ACTOR = 32768;
    private static final int MAX_TOWER_COUNT = 20;
    private static final int MAX_TOWER_RESERVED_BLOCKS = 560;
    private static final double DECORATIVE_TO_SOVEREIGN_TOWER_SPACING = 64.0D;
    private static final double SENSOR_RANGE = 192.0D;
    private static final Set<UUID> BEAM_VICTIMS = new HashSet<>();
    private static final java.util.Random RANDOM = new java.util.Random();
    private static final ServerBossEvent BOSS_BAR = new ServerBossEvent(
            net.minecraft.network.chat.Component.translatable("boss.alicemod.nameless_princess"),
            BossEvent.BossBarColor.PURPLE, BossEvent.BossBarOverlay.PROGRESS);
    private static final ThreadLocal<Integer> BOSS_BAR_MUTATION_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static long lastBossBarIntegrity = -1L;
    private static MinecraftServer lastServer;
    private static int lastServerTick = Integer.MIN_VALUE;
    private static UUID lastActorId;

    private NamelessPrincessAuthority() { }

    /** Exact identity test used by the generic BossEvent and ServerBossEvent guard mixins. */
    public static boolean isPrincessBossBar(BossEvent event) {
        return event != null && event == BOSS_BAR;
    }

    /** Internal owner-side BossBar changes remain permitted by the protection mixins. */
    public static boolean isInternalBossBarMutation() {
        return BOSS_BAR_MUTATION_DEPTH.get() > 0;
    }

    private static BossBarMutationScope beginBossBarMutation() {
        BOSS_BAR_MUTATION_DEPTH.set(BOSS_BAR_MUTATION_DEPTH.get() + 1);
        return new BossBarMutationScope();
    }

    private static final class BossBarMutationScope implements AutoCloseable {
        private boolean closed;
        @Override public void close() {
            if (closed) return;
            closed = true;
            int next = BOSS_BAR_MUTATION_DEPTH.get() - 1;
            if (next <= 0) BOSS_BAR_MUTATION_DEPTH.remove();
            else BOSS_BAR_MUTATION_DEPTH.set(next);
        }
    }

    /** Used by the existing sovereign erasure lifecycle; never creates a second boss bar. */
    public static ServerBossEvent princessBossBarForErasure() {
        return BOSS_BAR;
    }

    /**
     * The sovereign blade's only Princess interaction. The Princess remains an
     * independent Actor: this method aims at one visual anchor coordinate and
     * writes only the Actor encounter record. It never queries an Entity,
     * creates a bounding box, calls hurt(), or registers a collision shape.
     */
    public enum BladeTechniqueResult { NOT_TARGETED, HIT, COOLDOWN }

    public static BladeTechniqueResult trySovereignBladeTechnique(ServerPlayer player,
                                                                   ItemStack bladeStack,
                                                                   int mode,
                                                                   boolean charged) {
        if (player == null || player.isCreative() || player.isSpectator()
                || bladeStack == null || bladeStack.isEmpty()
                || !bladeStack.is(AliceMOD.NAMELESS_SOVEREIGN_BLADE.get())
                || mode < 0 || mode > 2) return BladeTechniqueResult.NOT_TARGETED;

        PrincessPresenceSavedData actor = PrincessPresenceSavedData.get(player.serverLevel().getServer());
        if (!actor.isPresent() || actor.actorId() == null || actor.isDefeated()
                || actor.introTicks() > 0
                || !player.serverLevel().dimension().location().toString().equals(actor.dimension())) {
            return BladeTechniqueResult.NOT_TARGETED;
        }

        // Point aiming only. This is intentionally not an AABB, hitbox, entity lookup,
        // projectile collision, or any other Minecraft damage/collision mechanism.
        Vec3 visualAnchor = new Vec3(actor.x(), actor.y() + 2.25D, actor.z());
        Vec3 eye = player.getEyePosition();
        Vec3 toAnchor = visualAnchor.subtract(eye);
        double distanceSqr = toAnchor.lengthSqr();
        int technique = mode * 2 + (charged ? 1 : 0);
        double[] ranges = {72.0D, 104.0D, 132.0D, 156.0D, 188.0D, 224.0D};
        if (distanceSqr < 1.0D || distanceSqr > ranges[technique] * ranges[technique]) {
            return BladeTechniqueResult.NOT_TARGETED;
        }
        Vec3 direction = toAnchor.normalize();
        if (player.getLookAngle().normalize().dot(direction) < 0.9945D) {
            return BladeTechniqueResult.NOT_TARGETED;
        }
        BlockHitResult obstruction = player.serverLevel().clip(new ClipContext(
                eye, visualAnchor, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (obstruction.getType() != HitResult.Type.MISS
                && obstruction.getLocation().distanceToSqr(eye) + 0.25D < distanceSqr) {
            return BladeTechniqueResult.NOT_TARGETED;
        }

        long[] basePower = {80_000L, 220_000L, 480_000L, 850_000L, 1_200_000L, 1_700_000L};
        int[] cooldowns = {20, 80, 120, 180, 240, 480};
        String cooldownTag = "AliceMOD.SovereignPrincessTechnique." + technique;
        long now = player.serverLevel().getGameTime();
        long readyAt = player.getPersistentData().getLong(cooldownTag);
        if (readyAt > now) {
            long seconds = Math.max(1L, (readyAt - now + 19L) / 20L);
            player.displayClientMessage(Component.translatable(
                    "message.alicemod.sovereign_blade_cooldown", seconds), true);
            return BladeTechniqueResult.COOLDOWN;
        }

        player.getPersistentData().putLong(cooldownTag, now + cooldowns[technique]);
        double phaseScale = actor.phase() >= 3 ? 0.62D : actor.phase() == 2 ? 0.78D : 1.0D;
        long progressApplied = Math.max(1L, Math.round(basePower[technique] * phaseScale));
        long remaining = actor.applySovereignBladeImpact(progressApplied, player.getUUID());
        ServerLevel level = player.serverLevel();
        BlockPos soundPos = BlockPos.containing(visualAnchor);
        int particleCount = 24 + technique * 16;
        level.sendParticles(ParticleTypes.CRIT, visualAnchor.x, visualAnchor.y, visualAnchor.z,
                particleCount, 1.4D + technique * 0.25D, 1.8D, 1.4D + technique * 0.25D,
                0.22D + technique * 0.025D);
        level.sendParticles(ParticleTypes.END_ROD, visualAnchor.x, visualAnchor.y, visualAnchor.z,
                12 + technique * 8, 1.0D + technique * 0.22D, 1.2D + technique * 0.2D,
                1.0D + technique * 0.22D, 0.04D + technique * 0.01D);
        if (technique >= 3) {
            level.sendParticles(ParticleTypes.REVERSE_PORTAL, visualAnchor.x, visualAnchor.y,
                    visualAnchor.z, 36 + technique * 12, 1.4D, 1.8D, 1.4D, 0.08D);
        }
        if (technique == 5) {
            level.sendParticles(ParticleTypes.FLASH, visualAnchor.x, visualAnchor.y, visualAnchor.z,
                    1, 0.0D, 0.0D, 0.0D, 0.0D);
            level.playSound(null, soundPos, SoundEvents.WARDEN_SONIC_BOOM,
                    net.minecraft.sounds.SoundSource.PLAYERS, 5.0F, 0.55F);
            level.playSound(null, soundPos, SoundEvents.LIGHTNING_BOLT_THUNDER,
                    net.minecraft.sounds.SoundSource.PLAYERS, 3.2F, 0.62F);
        } else {
            level.playSound(null, soundPos,
                    technique >= 2 ? SoundEvents.WARDEN_SONIC_BOOM : SoundEvents.PLAYER_ATTACK_SWEEP,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1.8F + technique * 0.48F,
                    Math.max(0.45F, 1.25F - technique * 0.12F));
        }

        if (actor.isDefeated()) {
            player.displayClientMessage(Component.translatable(
                    "message.alicemod.nameless_princess_defeated_by_blade"), false);
        } else {
            player.displayClientMessage(Component.translatable(
                    "message.alicemod.sovereign_blade_hit", progressApplied, remaining,
                    Component.translatable("message.alicemod.sovereign_blade_technique." + technique)), true);
        }
        return BladeTechniqueResult.HIT;
    }

    private static boolean alicemod$blockedForeignAuthorityMutation(String operation) {
        return SovereignActorIngressGate.shouldBlock("nameless-princess-authority", operation);
    }

    /** The Forge event and direct MinecraftServer mixin share this idempotent tick gate. */
    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void rejectWorldProjection(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof NamelessPrincessEntity) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent public static void onServerStopping(ServerStoppingEvent event) { onServerStopped(); }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) tickFromServerMixin(event.getServer());
    }

    public static synchronized void tickFromServerMixin(MinecraftServer server) {
        if (server == null || !server.isRunning()) return;
        int tick = server.getTickCount();
        if (lastServer != server) {
            lastServer = server;
            lastServerTick = Integer.MIN_VALUE;
            lastActorId = null;
        }
        if (lastServerTick == tick) return;
        lastServerTick = tick;
        // Damage/erasure transaction completion is independent of the Princess Actor VM.
        // Run its bounded due queue before optional actor-runtime health checks can return.
        SovereignErasureService.tickRetries(server);
        if (alicemod$blockedForeignAuthorityMutation("NamelessPrincessAuthority.tickFromServerMixin")) return;
        UECS.observeTaskState("nameless-princess-authority", NamelessPrincessAuthority.class.getName(), true, tick);

        SovereignActorRuntime runtime = SovereignActorRuntime.get();
        if (!runtime.ensureRunningInline(actorStorePath(server))) {
            AliceMOD.LOGGER.error("Nameless Princess independent Actor runtime is unavailable: {}", runtime.lastFailure());
            return;
        }
        runtime.advanceInline();
        SovereignStartupDiagnostics.recordAuthorityTick(tick);
        PrincessPresenceSavedData actor = PrincessPresenceSavedData.get(server);
        reconcileActorStore(server, actor, runtime);
        NamelessPrincessDomain.refresh(server, actor);
        AliceResilienceManager.observe(server, actor, runtime);
        if (!actor.isPresent() || actor.actorId() == null) {
            UECS.clearNamelessPrincessActor(tick);
            clearBossBar();
            return;
        }
        if (!actor.actorId().equals(lastActorId)) {
            BEAM_VICTIMS.clear();
            lastActorId = actor.actorId();
        }

        if (actor.logicalTick() % 20L == 0L) {
            UECS.observeNamelessPrincessActor(actor.actorId(), actor.dimension(),
                    actor.x(), actor.y(), actor.z(), actor.logicalTick());
            UECS.observeTaskState("sovereign-actor-runtime:inline", SovereignActorRuntime.class.getName(),
                    true, actor.logicalTick());
            SovereignActorRuntime.Snapshot runtimeSnapshot = runtime.snapshot();
            UECS.verifyNamelessPrincessActor(actor.actorId(), actor.dimension(),
                    runtimeSnapshot == null ? null : runtimeSnapshot.id(),
                    runtimeSnapshot == null ? "unknown" : runtimeSnapshot.dimension(),
                    runtimeSnapshot != null && runtimeSnapshot.presence() == SovereignActorRuntime.Presence.PRESENT,
                    actor.logicalTick());
        }
        ServerLevel level = resolveLevel(server, actor.dimension());
        if (level == null) {
            // Presence remains in both independent stores while the dimension is unavailable.
            publishActor(runtime, actor);
            runtime.persistNow();
            clearBossBar();
            return;
        }
        actor.advanceTick();
        if (actor.isDefeated()) {
            tickDefeatSequence(level, actor, runtime);
            return;
        }
        updateSovereignPhase(level, actor);
        // The world-end services are driven by the real server Actor clock; no fake LivingEntity tick is involved.
        boolean arrivalSequenceActive = actor.introTicks() > 0;
        int arrivalActionAge = arrivalSequenceActive ? Math.max(0, 400 - actor.introTicks()) : actor.actionTicks();
        NamelessWorldEndController.tick(level, actor.actorId(), actor.x(), actor.y(), actor.z(),
                actor.logicalTick(), arrivalSequenceActive, arrivalActionAge);
        if (actor.logicalTick() >= 400L && actor.logicalTick() % 200L == 1L) {
            BlockPos pulse = BlockPos.containing(actor.x(), actor.y(), actor.z());
            level.playSound(null, pulse, net.minecraft.sounds.SoundEvents.WARDEN_SONIC_BOOM,
                    net.minecraft.sounds.SoundSource.HOSTILE, 5.0F, 0.52F);
            level.playSound(null, pulse, net.minecraft.sounds.SoundEvents.LIGHTNING_BOLT_THUNDER,
                    net.minecraft.sounds.SoundSource.HOSTILE, 2.2F, 0.78F);
        }
        // The new world-end controller owns the full loaded-surface corruption queue;
        // do not also run the old slow three-block-per-step erosion pass.
        advanceTowerNetwork(level, actor);
        if (actor.introTicks() > 0) {
            if (actor.introTicks() <= 40) updateBossBar(level, actor);
            else clearBossBar();
            runArrivalSequence(level, actor);
            publishActor(runtime, actor);
            // The client projection also carries the world-sky state. Its renderer suppresses
            // the Princess model until the final two seconds, while the apocalypse sky is active
            // throughout the reconstruction sequence.
            emitModelProjection(level, actor);
            if (actor.introTicks() > 40) emitReconstructionPrelude(level, actor);
            return;
        }
        updateBossBar(level, actor);
        LivingEntity target = findTarget(level, actor);
        if (target != null) {
            actor.setTargetId(target.getUUID());
            Vec3 origin = actorPosition(actor).add(0.0D, 2.25D, 0.0D);
            Vec3 aim = target.getEyePosition().subtract(origin);
            setAim(actor, aim);
            if (actor.action() == ACTION_IDLE) {
                flyAroundTarget(actor, target);
                actor.decrementCooldown();
                if (actor.cooldown() <= 0) beginNextAttack(level, actor, target);
            } else {
                runAction(level, actor, target);
            }
        } else {
            actor.setTargetId(null);
            if (actor.action() != ACTION_IDLE) setAction(actor, ACTION_IDLE);
            actor.setPitch(Mth.lerp(0.06F, actor.pitch(), 0.0F));
        }

        // The Actor is mirrored to the independent file store; the view is only a client particle.
        publishActor(runtime, actor);
        // The server Actor's transform is canonical. No server-side projection Entity exists.
        emitModelProjection(level, actor);
    }


    public static void onServerStopped() {
        if (alicemod$blockedForeignAuthorityMutation("NamelessPrincessAuthority.onServerStopped")) return;
        clearBossBar();
        BEAM_VICTIMS.clear();
        SovereignActorRuntime.get().close();
        lastServer = null;
        lastServerTick = Integer.MIN_VALUE;
        lastActorId = null;
        AliceWorldBridge.resetForServerStop();
        AliceResilienceManager.reset();
        PROJECTILE_BUDGETS.clear();
        NamelessWorldEndController.clear();
        NamelessPrincessDomain.clear();
        UECS.onServerStopped(0L);
    }

    /** Start the Minecraft-independent Actor clock before normal server ticks begin. */
    public static void onServerBooting(MinecraftServer server) {
        if (alicemod$blockedForeignAuthorityMutation("NamelessPrincessAuthority.onServerBooting")) return;
        if (server == null) return;
        SovereignActorRuntime runtime = SovereignActorRuntime.get();
        if (!runtime.ensureRunningInline(actorStorePath(server)))
            AliceMOD.LOGGER.error("Nameless Princess Actor runtime could not start: {}", runtime.lastFailure());
    }

    private static java.nio.file.Path actorStorePath(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("data")
                .resolve("alicemod_nameless_princess.actor");
    }

    /** Mirror world data into the independent Actor store, or recover it when level data is missing. */
    private static void reconcileActorStore(MinecraftServer server, PrincessPresenceSavedData actor,
                                            SovereignActorRuntime runtime) {
        Snapshot external = runtime.snapshot();

        // An independently persisted SUSPENDED marker is authoritative over stale level SavedData.
        // This closes the crash window between writing the external archive marker and marking
        // Minecraft SavedData archived. An explicit archive can therefore never resurrect on reboot.
        if (external != null && external.presence() == Presence.SUSPENDED
                && actor.isPresent() && external.id().equals(actor.actorId())) {
            UUID archivedId = actor.actorId();
            ServerLevel archivedLevel = resolveLevel(server, actor.dimension());
            if (archivedLevel != null) {
                try { PrincessTerrainSavedData.get(archivedLevel).beginRestore(archivedId, archivedLevel); }
                catch (Throwable failure) { AliceMOD.LOGGER.error("Princess terrain restore was deferred during archive reconciliation", failure); }
                removeOwnedArtifacts(archivedLevel, archivedId, actor);
            }
            actor.archive();
            clearBossBar();
            BEAM_VICTIMS.clear();
            AliceMOD.LOGGER.info("Reconciled archived Nameless Princess Actor {} without resurrection", archivedId);
            return;
        }

        if (!actor.isPresent() && external != null && external.presence() == Presence.PRESENT) {
            actor.restoreFromExternalActor(external);
            AliceMOD.LOGGER.warn("Recovered Nameless Princess Actor {} from its independent store", external.id());
        }
        if (actor.isPresent()) publishActor(runtime, actor);

        for (SovereignActorRuntime.Command command : runtime.drainCommands(8)) {
            if (command == null || command.kind() != SovereignActorRuntime.CommandKind.REASSERT_PRESENCE) continue;
            Snapshot current = runtime.snapshot();
            if (current == null || current.presence() != Presence.PRESENT
                    || !current.id().equals(command.actorId())) continue;
            if (!actor.isPresent()) actor.restoreFromExternalActor(current);
        }
    }

    private static void removeOwnedArtifacts(ServerLevel level, UUID actorId, PrincessPresenceSavedData actor) {
        if (level == null || actorId == null || actor == null) return;
        AABB region = new AABB(actor.domainOriginX() - 288.0D, level.getMinBuildHeight(), actor.domainOriginZ() - 288.0D,
                actor.domainOriginX() + 288.0D, level.getMaxBuildHeight(), actor.domainOriginZ() + 288.0D);
        for (ReconstructedKinEntity kin : level.getEntitiesOfClass(ReconstructedKinEntity.class, region,
                entity -> actorId.equals(entity.getPrincessUuid()))) kin.discard();
        for (PrincessProjectileEntity projectile : level.getEntitiesOfClass(PrincessProjectileEntity.class, region,
                entity -> actorId.equals(entity.getOwnerActorId()))) projectile.discard();
        for (PrincessBlockShardEntity shard : level.getEntitiesOfClass(PrincessBlockShardEntity.class, region,
                entity -> actorId.equals(entity.getOwnerActorId()))) shard.discard();
    }

    private static void publishActor(SovereignActorRuntime runtime, PrincessPresenceSavedData actor) {
        if (runtime == null || actor == null || !actor.isPresent() || actor.actorId() == null) return;
        Snapshot desired = new Snapshot(actor.actorId(), Presence.PRESENT, actor.dimension(),
                actor.x(), actor.y(), actor.z(), actor.yaw(), actor.pitch(), actor.logicalTick(),
                runtime.runtimeClock(), actor.action(), actor.actionTicks(), actor.introTicks(), actor.cooldown(),
                actor.phase(), actor.terrainCursor(), actor.projectileCursor(), actor.targetId());
        MinecraftServer server = lastServer;
        // The Actor mirror is kept current every tick. Every twentieth logical tick, the
        // same operation is routed through AliceWorldBridge and verified against the actual
        // immutable runtime snapshot; this bounds journal traffic while retaining the fast path.
        if (server == null || !server.isSameThread() || (actor.logicalTick() % 20L) != 0L) {
            if (server == null || server.isSameThread()) runtime.publish(desired);
            return;
        }
        AliceWorldBridge.executeIfChanged(server, actor.actorId(), actor.dimension(), "ACTOR_MIRROR_SYNC",
                actor.stateVersion(), desired.toString(), "periodic canonical SavedData -> Actor Store snapshot",
                () -> runtime.isRunning() && runtime.isInlineMode(),
                () -> runtime.publish(desired),
                () -> snapshotMatches(runtime.snapshot(), desired));
    }

    private static boolean snapshotMatches(Snapshot actual, Snapshot expected) {
        if (actual == null || expected == null) return false;
        return expected.id().equals(actual.id()) && actual.presence() == expected.presence()
                && expected.dimension().equals(actual.dimension())
                && Double.compare(expected.x(), actual.x()) == 0
                && Double.compare(expected.y(), actual.y()) == 0
                && Double.compare(expected.z(), actual.z()) == 0
                && Float.compare(expected.yaw(), actual.yaw()) == 0
                && Float.compare(expected.pitch(), actual.pitch()) == 0
                && expected.worldTick() == actual.worldTick()
                && expected.action() == actual.action()
                && expected.actionTicks() == actual.actionTicks()
                && expected.introTicks() == actual.introTicks()
                && expected.cooldown() == actual.cooldown()
                && expected.phase() == actual.phase()
                && expected.terrainCursor() == actual.terrainCursor()
                && expected.projectileCursor() == actual.projectileCursor()
                && java.util.Objects.equals(expected.targetId(), actual.targetId());
    }

    private static ServerLevel resolveLevel(MinecraftServer server, String dimension) {
        ResourceLocation id = ResourceLocation.tryParse(dimension);
        if (id == null) return null;
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
    }


    private static void runArrivalSequence(ServerLevel level, PrincessPresenceSavedData actor) {
        final int totalTicks = 400;
        int elapsed = totalTicks - actor.introTicks();
        actor.setAction(ACTION_RECONSTRUCTION);
        actor.setActionTicks(elapsed);

        // A distinct, slowly expanding field. Terrain is converted incrementally by the bounded
        // journal; no mass block operation or unloaded chunk is touched.
        if (elapsed == 1) level.playSound(null, BlockPos.containing(actorPosition(actor)),
                SoundEvents.WARDEN_SONIC_CHARGE, net.minecraft.sounds.SoundSource.HOSTILE, 2.4F, 0.42F);
        if (elapsed == 80 || elapsed == 180 || elapsed == 280 || elapsed == 360) {
            level.playSound(null, BlockPos.containing(actorPosition(actor)),
                    SoundEvents.RESPAWN_ANCHOR_CHARGE, net.minecraft.sounds.SoundSource.HOSTILE,
                    2.5F + elapsed * 0.001F, 0.5F + elapsed * 0.0007F);
        }
        // Four guardians are created only at the end of the arrival sequence, never during prep.
        if (elapsed == 399) {
            for (int i = 0; i < 4; i++) {
                double angle = i * (Math.PI * 0.5D) + elapsed * 0.009D;
                Vec3 p = actorPosition(actor).add(Math.cos(angle) * (8.0D + i), 0.0D,
                        Math.sin(angle) * (8.0D + i));
                createReconstructedKin(level, actor, p, (float)(angle * Mth.RAD_TO_DEG));
            }
        }

        actor.decrementIntroTicks();
        if (actor.introTicks() == 0) {
            // Final manifestation: a strong radial burst after the full 20-second reconstruction.
            Vec3 center = actorPosition(actor).add(0.0D, 1.0D, 0.0D);
            level.playSound(null, BlockPos.containing(center),
                    SoundEvents.RESPAWN_ANCHOR_DEPLETE.value(), net.minecraft.sounds.SoundSource.HOSTILE, 4.0F, 0.42F);
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.FLASH,
                    center.x, center.y + 2.0D, center.z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.REVERSE_PORTAL,
                    center.x, center.y, center.z, 180, 7.0D, 3.5D, 7.0D, 0.12D);
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,
                    center.x, center.y, center.z, 96, 5.0D, 2.5D, 5.0D, 0.08D);
            setAction(actor, ACTION_IDLE);
            actor.setCooldown(54);
            actor.markDirtyNow();
        }
    }

    private static void emitReconstructionPrelude(ServerLevel level, PrincessPresenceSavedData actor) {
        int elapsed = 400 - actor.introTicks();
        double maxRadius = 5.0D + (Math.min(400, elapsed) / 400.0D) * 51.0D;
        Vec3 center = actorPosition(actor);
        for (ServerPlayer viewer : level.players()) {
            if (!isViewerInSovereignProjectionRange(level, viewer, center.x, center.y, center.z)) continue;
            // A rotating wavefront, with independent vertical and horizontal dispersion.
            if ((elapsed & 3) == 0) {
                double phase = elapsed * 0.071D;
                for (int i = 0; i < 12; i++) {
                    double a = phase + i * (Math.PI * 2.0D / 12.0D);
                    double r = maxRadius * (0.88D + 0.12D * Math.sin(i * 1.7D + phase));
                    double x = center.x + Math.cos(a) * r;
                    double z = center.z + Math.sin(a) * r;
                    level.sendParticles(viewer, net.minecraft.core.particles.ParticleTypes.REVERSE_PORTAL,
                            true, x, center.y + 0.25D + Math.sin(phase + i) * 0.8D, z,
                            2, 0.35D, 0.55D, 0.35D, 0.025D);
                    level.sendParticles(viewer, net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK,
                            true, x, center.y + 0.1D, z, 1, 0.18D, 0.35D, 0.18D, 0.015D);
                }
            }
            if (elapsed > 320 && (elapsed & 1) == 0) {
                level.sendParticles(viewer, net.minecraft.core.particles.ParticleTypes.END_ROD,
                        true, center.x, center.y + 2.0D, center.z, 3,
                        1.8D, 2.2D, 1.8D, 0.045D);
            }
        }
    }

    private static void updateSovereignPhase(ServerLevel level, PrincessPresenceSavedData actor) {
        int timePhase = actor.logicalTick() >= 3600L ? 3 : actor.logicalTick() >= 1800L ? 2 : 1;
        int integrityPhase = actor.encounterIntegrity() <= 2_000_000L ? 3
                : actor.encounterIntegrity() <= 5_000_000L ? 2 : 1;
        int next = Math.max(timePhase, integrityPhase);
        if (next <= actor.phase()) return;
        actor.setPhase(next);
        Vec3 center = actorPosition(actor).add(0.0D, 2.0D, 0.0D);
        level.playSound(null, BlockPos.containing(center), AliceMOD.PRINCESS_PHASE_SHIFT.get(),
                net.minecraft.sounds.SoundSource.HOSTILE, 3.2F, next == 2 ? 0.78F : 0.55F);
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(center) <= 112.0D * 112.0D) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "message.alicemod.nameless_phase", next), true);
            }
        }
        for (int i = 0; i < next * 2; i++) {
            double angle = (Math.PI * 2.0D * i) / (next * 2) + actor.logicalTick() * 0.011D;
            Vec3 spawn = actorPosition(actor).add(Math.cos(angle) * (7.0D + next),
                    0.0D, Math.sin(angle) * (7.0D + next));
            createReconstructedKin(level, actor, spawn, (float)(angle * Mth.RAD_TO_DEG));
        }
    }

    private static void updateBossBar(ServerLevel level, PrincessPresenceSavedData actor) {
        if (level == null || actor == null || level.getServer() == null) return;
        java.util.Set<UUID> desiredPlayers = new java.util.HashSet<>();
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(actor.x(), actor.y(), actor.z()) <= 256.0D * 256.0D) {
                desiredPlayers.add(player.getUUID());
            }
        }
        String fingerprint = actor.dimension() + "|" + actor.encounterIntegrity() + "|" + desiredPlayers.stream()
                .map(UUID::toString).sorted().collect(java.util.stream.Collectors.joining(","));
        float desiredProgress = Mth.clamp(actor.encounterIntegrity()
                / (float) PrincessPresenceSavedData.MAX_ENCOUNTER_INTEGRITY, 0.0F, 1.0F);
        AliceWorldBridge.executeIfChanged(level.getServer(), actor.actorId(), actor.dimension(),
                "BOSS_BAR_UPDATE", actor.stateVersion(), fingerprint,
                "ensure the Princess ServerBossEvent matches the canonical Actor encounter state",
                () -> actor.isPresent() && actor.actorId() != null && level.getServer().isSameThread(),
                () -> {
                    try (BossBarMutationScope ignored = beginBossBarMutation()) {
                        BOSS_BAR.setVisible(true);
                        BOSS_BAR.setProgress(desiredProgress);
                        if (lastBossBarIntegrity != actor.encounterIntegrity()) {
                            BOSS_BAR.setName(Component.translatable("boss.alicemod.nameless_princess")
                                    .append(Component.literal("  " + String.format(java.util.Locale.ROOT, "%,d / %,d",
                                            actor.encounterIntegrity(), PrincessPresenceSavedData.MAX_ENCOUNTER_INTEGRITY))));
                            lastBossBarIntegrity = actor.encounterIntegrity();
                        }
                        for (ServerPlayer player : level.players()) {
                            boolean near = desiredPlayers.contains(player.getUUID());
                            boolean tracked = BOSS_BAR.getPlayers().contains(player);
                            if (near && !tracked) BOSS_BAR.addPlayer(player);
                            else if (!near && tracked) BOSS_BAR.removePlayer(player);
                        }
                        for (ServerPlayer tracked : java.util.List.copyOf(BOSS_BAR.getPlayers())) {
                            if (tracked.serverLevel() != level) BOSS_BAR.removePlayer(tracked);
                        }
                    }
                    UECS.observeBossBarRegistration("nameless-princess-presence", BOSS_BAR.getPlayers().size(),
                            actor.actorId(), actor.logicalTick());
                },
                () -> BOSS_BAR.isVisible()
                        && Math.abs(BOSS_BAR.getProgress() - desiredProgress) < 0.0001F
                        && BOSS_BAR.getPlayers().stream().map(ServerPlayer::getUUID).collect(java.util.stream.Collectors.toSet())
                        .equals(desiredPlayers));
    }

    private static void clearBossBar() {
        Runnable clear = () -> {
            try (BossBarMutationScope ignored = beginBossBarMutation()) {
                for (ServerPlayer tracked : java.util.List.copyOf(BOSS_BAR.getPlayers())) BOSS_BAR.removePlayer(tracked);
                BOSS_BAR.removeAllPlayers();
                BOSS_BAR.setVisible(false);
            }
            lastBossBarIntegrity = -1L;
            UECS.observeBossBarRegistration("nameless-princess-presence", 0, lastActorId, 0L);
        };
        MinecraftServer server = lastServer;
        if (server != null && server.isSameThread() && server.overworld() != null) {
            AliceWorldBridge.executeIfChanged(server, lastActorId, "minecraft:overworld", "BOSS_BAR_CLEAR",
                    Math.max(0L, server.getTickCount()), "hidden", "remove all Princess BossBar viewers and hide the bar",
                    () -> server.isSameThread(), clear,
                    () -> !BOSS_BAR.isVisible() && BOSS_BAR.getPlayers().isEmpty());
        } else {
            // During very early bootstrap or after a server reference is unavailable, keep
            // the historical idempotent cleanup path rather than leaving a stale bar.
            clear.run();
        }
    }

    /** The defeat finale belongs to the independent Actor, not an Entity death lifecycle. */
    private static void tickDefeatSequence(ServerLevel level, PrincessPresenceSavedData actor,
                                           SovereignActorRuntime runtime) {
        if (actor.defeatTicks() == 0) {
            actor.setAction(ACTION_IDLE);
            actor.setTargetId(null);
            NamelessWorldEndController.stop(actor.actorId());
            BlockPos center = BlockPos.containing(actor.x(), actor.y() + 2.0D, actor.z());
            level.playSound(null, center, SoundEvents.LIGHTNING_BOLT_THUNDER,
                    net.minecraft.sounds.SoundSource.HOSTILE, 5.0F, 0.48F);
            level.playSound(null, center, SoundEvents.WARDEN_SONIC_BOOM,
                    net.minecraft.sounds.SoundSource.HOSTILE, 3.0F, 0.62F);
            for (ServerPlayer viewer : level.players()) {
                if (viewer.distanceToSqr(actor.x(), actor.y(), actor.z()) <= 288.0D * 288.0D) {
                    NetworkHandler.sendPrincessDefeatCinematic(viewer, actor.actorId(), 180);
                    viewer.displayClientMessage(Component.translatable(
                            "message.alicemod.nameless_princess_finale"), false);
                }
            }
        }

        int age = actor.defeatTicks();
        Vec3 anchor = actorPosition(actor).add(0.0D, 2.25D, 0.0D);
        if (age % 6 == 0) {
            level.sendParticles(ParticleTypes.REVERSE_PORTAL, anchor.x, anchor.y, anchor.z,
                    24, 2.8D, 2.4D, 2.8D, 0.075D);
            level.sendParticles(ParticleTypes.END_ROD, anchor.x, anchor.y, anchor.z,
                    12, 1.4D, 1.8D, 1.4D, 0.04D);
        }
        updateBossBar(level, actor);
        actor.advanceDefeatTick();
        publishActor(runtime, actor);
        emitModelProjection(level, actor);
        if (actor.defeatTicks() >= 180) {
            // Restore the world only after the full nine-second defeat presentation.
            archive(level);
        }
    }

    private static LivingEntity findTarget(ServerLevel level, PrincessPresenceSavedData actor) {
        AABB search = actorBox(actor).inflate(SENSOR_RANGE, 112.0D, SENSOR_RANGE);
        LivingEntity existing = actor.targetId() == null ? null : findLiving(level, actor.targetId());
        if (existing != null && !existing.isRemoved()
                && distanceSquaredToEntityBounds(existing, actor.x(), actor.y(), actor.z()) <= SENSOR_RANGE * SENSOR_RANGE
                && !PrincessCombat.isFriendlyActor(actor.actorId(), existing)) return existing;
        return level.getEntitiesOfClass(LivingEntity.class, search,
                        candidate -> !candidate.isRemoved() && !(candidate instanceof Player player && player.isSpectator())
                                && !PrincessCombat.isFriendlyActor(actor.actorId(), candidate))
                .stream().min(Comparator.comparingDouble(candidate ->
                        distanceSquaredToEntityBounds(candidate, actor.x(), actor.y(), actor.z())))
                .orElse(null);
    }

    private static double distanceSquaredToEntityBounds(Entity entity, double x, double y, double z) {
        AABB bounds = entity.getBoundingBox();
        double dx = x < bounds.minX ? bounds.minX - x : x > bounds.maxX ? x - bounds.maxX : 0.0D;
        double dy = y < bounds.minY ? bounds.minY - y : y > bounds.maxY ? y - bounds.maxY : 0.0D;
        double dz = z < bounds.minZ ? bounds.minZ - z : z > bounds.maxZ ? z - bounds.maxZ : 0.0D;
        return dx * dx + dy * dy + dz * dz;
    }

    private static LivingEntity findLiving(ServerLevel level, UUID id) {
        Entity entity = level.getEntity(id);
        return entity instanceof LivingEntity living ? living : null;
    }

    private static AABB actorBox(PrincessPresenceSavedData actor) {
        return new AABB(actor.x() - 1.5D, actor.y(), actor.z() - 1.5D,
                actor.x() + 1.5D, actor.y() + 4.5D, actor.z() + 1.5D);
    }

    private static Vec3 actorPosition(PrincessPresenceSavedData actor) { return new Vec3(actor.x(), actor.y(), actor.z()); }

    private static void setPosition(PrincessPresenceSavedData actor, Vec3 position) {
        if (position == null || !Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z)) return;
        actor.setTransform(position.x, position.y, position.z, actor.yaw(), actor.pitch());
    }

    private static Vec3 aimDirection(PrincessPresenceSavedData actor) {
        double yaw = Math.toRadians(actor.yaw());
        double pitch = Math.toRadians(actor.pitch());
        double horizontal = Math.cos(pitch);
        return new Vec3(-Math.sin(yaw) * horizontal, -Math.sin(pitch), Math.cos(yaw) * horizontal).normalize();
    }

    private static void setAim(PrincessPresenceSavedData actor, Vec3 direction) {
        Vec3 safe = direction.lengthSqr() < 1.0E-6D ? aimDirection(actor) : direction.normalize();
        float yaw = (float) (Mth.atan2(-safe.x, safe.z) * Mth.RAD_TO_DEG);
        float pitch = (float) (-Mth.atan2(safe.y, Math.sqrt(safe.x * safe.x + safe.z * safe.z)) * Mth.RAD_TO_DEG);
        actor.setTransform(actor.x(), actor.y(), actor.z(), yaw, pitch);
    }

    private static void flyAroundTarget(PrincessPresenceSavedData actor, LivingEntity target) {
        Vec3 offset = target.position().subtract(actorPosition(actor));
        double distance = offset.length();
        Vec3 desired;
        if (distance > 23.0D) desired = offset.normalize().scale(0.34D);
        else if (distance < 13.0D) desired = offset.normalize().scale(-0.18D).add(0.0D, 0.05D, 0.0D);
        else {
            double phase = actor.logicalTick() * 0.027D;
            desired = new Vec3(-Math.sin(phase) * 0.20D, Math.sin(phase * 0.73D) * 0.045D, Math.cos(phase) * 0.20D);
        }
        desired = desired.add(0.0D, Mth.clamp((target.getY() + 4.0D - actor.y()) * 0.012D, -0.12D, 0.12D), 0.0D);
        Vec3 next = actorPosition(actor).add(desired);
        if (isLoaded(actorDimensionLevel(target), next)) setPosition(actor, next);
    }

    private static ServerLevel actorDimensionLevel(LivingEntity target) {
        return target.level() instanceof ServerLevel server ? server : null;
    }

    private static boolean isLoaded(ServerLevel level, Vec3 position) {
        return level != null && level.hasChunkAt(BlockPos.containing(position));
    }

    private static void beginNextAttack(ServerLevel level, PrincessPresenceSavedData actor, LivingEntity target) {
        // ACTION_RIFT_BEAM is entered only after the full charge animation; never roll it directly.
        int[] choices = {ACTION_RIFT_CHARGE, ACTION_VOID_FALL, ACTION_ELEMENTAL_CIRCLES,
                ACTION_DANMAKU, ACTION_METEOR, ACTION_TELEPORT, ACTION_RECONSTRUCTION,
                ACTION_VOID_CASCADE, ACTION_GRAVITY_WELL, ACTION_NULL_LATTICE};
        int selected = choices[RANDOM.nextInt(choices.length)];
        if (selected == actor.action()) {
            for (int i = 0; i < choices.length; i++) {
                if (choices[i] == selected) {
                    selected = choices[(i + 1) % choices.length];
                    break;
                }
            }
        }
        if (selected == ACTION_RECONSTRUCTION
                && level.getEntitiesOfClass(ReconstructedKinEntity.class, actorBox(actor).inflate(128.0D)).size() >= MAX_ALLIES) {
            selected = ACTION_ELEMENTAL_CIRCLES;
        }
        if (actor.phase() >= 3 && RANDOM.nextFloat() < 0.34F && selected != ACTION_RIFT_CHARGE) {
            // Late phase combines movement with pressure instead of repeating one isolated spell.
            selected = RANDOM.nextBoolean() ? ACTION_TELEPORT : ACTION_DANMAKU;
        }
        setAction(actor, selected);
        BlockPos soundPos = BlockPos.containing(actorPosition(actor));
        if (selected == ACTION_RIFT_CHARGE) level.playSound(null, soundPos,
                AliceMOD.PRINCESS_CHARGE.get(), net.minecraft.sounds.SoundSource.HOSTILE, 2.8F, 0.74F);
        else if (selected == ACTION_RECONSTRUCTION) level.playSound(null, soundPos,
                AliceMOD.PRINCESS_RECONSTRUCT.get(), net.minecraft.sounds.SoundSource.HOSTILE, 2.6F, 0.8F);
        else if (selected == ACTION_ELEMENTAL_CIRCLES) level.playSound(null, soundPos,
                AliceMOD.PRINCESS_ELEMENTAL.get(), net.minecraft.sounds.SoundSource.HOSTILE, 2.35F, 0.82F);
        else if (selected == ACTION_DANMAKU) level.playSound(null, soundPos,
                AliceMOD.PRINCESS_DANMAKU.get(), net.minecraft.sounds.SoundSource.HOSTILE, 2.15F, 0.9F);
        else if (selected == ACTION_METEOR) level.playSound(null, soundPos,
                AliceMOD.PRINCESS_METEOR.get(), net.minecraft.sounds.SoundSource.HOSTILE, 3.2F, 0.72F);
        else if (selected == ACTION_TELEPORT) level.playSound(null, soundPos,
                AliceMOD.PRINCESS_PHASE_SHIFT.get(), net.minecraft.sounds.SoundSource.HOSTILE, 2.0F, 0.66F);
        else if (selected == ACTION_VOID_FALL) level.playSound(null, soundPos,
                AliceMOD.PRINCESS_ERASURE.get(), net.minecraft.sounds.SoundSource.HOSTILE, 2.4F, 0.58F);
    }

    private static void setAction(PrincessPresenceSavedData actor, int action) {
        actor.setAction(action);
        if (action == ACTION_RIFT_CHARGE || action == ACTION_RIFT_BEAM) BEAM_VICTIMS.clear();
    }

    private static void runAction(ServerLevel level, PrincessPresenceSavedData actor, LivingEntity target) {
        int action = actor.action();
        int ticks = actor.actionTicks() + 1;
        actor.setActionTicks(ticks);
        Vec3 origin = actorPosition(actor).add(0.0D, 2.25D, 0.0D).add(aimDirection(actor).scale(2.0D));
        switch (action) {
            case ACTION_RIFT_CHARGE -> {
                setAim(actor, target.getEyePosition().subtract(origin));
                if (ticks >= BEAM_CHARGE_TICKS) {
                    setAction(actor, ACTION_RIFT_BEAM);
                    level.playSound(null, BlockPos.containing(actorPosition(actor)), AliceMOD.PRINCESS_DISCHARGE.get(),
                            net.minecraft.sounds.SoundSource.HOSTILE, 4.0F, 0.62F);
                }
            }
            case ACTION_RIFT_BEAM -> {
                setAim(actor, target.getEyePosition().subtract(origin));
                if (ticks % 8 == 1) applyAnnihilationBeam(level, actor, origin, aimDirection(actor));
                if (ticks >= BEAM_DURATION_TICKS) endAttack(actor, 75);
            }
            case ACTION_VOID_FALL -> {
                if (ticks == 40) {
                    Vec3 center = target.position().add(0.0D, 0.7D, 0.0D);
                    eraseArea(level, actor.actorId(), center, 11.0D, 7.0D, 11.0D);
                }
                if (ticks >= 58) endAttack(actor, 92);
            }
            case ACTION_ELEMENTAL_CIRCLES -> {
                if (ticks % Math.max(12, 24 - actor.phase() * 4) == 8 || ticks == 1) fireElementalWave(level, actor, target, ticks / 24 + actor.phase() * 2);
                if (ticks >= 142) endAttack(actor, 84);
            }
            case ACTION_DANMAKU -> {
                if (ticks % Math.max(3, 6 - actor.phase()) == 1 && actor.projectileCursor() < MAX_PROJECTILES - 5) fireSpiralVolley(level, actor, target, ticks);
                if (ticks >= 104) { actor.setProjectileCursor(0); endAttack(actor, 72); }
            }
            case ACTION_METEOR -> {
                if (ticks == 34 || ticks == 50 || ticks == 66 || (actor.phase() >= 3 && ticks == 78)) fireMeteorPattern(level, actor, target, ticks);
                if (ticks >= 94) endAttack(actor, 98);
            }
            case ACTION_TELEPORT -> {
                if (ticks == 28) teleportAroundTarget(level, actor, target);
                if (ticks >= 50) endAttack(actor, 50);
            }
            case ACTION_RECONSTRUCTION -> {
                if (ticks == 24 || ticks == 82) createReconstructedKin(level, actor,
                        target.position().add(RANDOM.nextDouble() * 8.0D - 4.0D, 0.0D, RANDOM.nextDouble() * 8.0D - 4.0D), target.getYRot());
                if (ticks >= 148) endAttack(actor, 110);
            }
            case ACTION_VOID_CASCADE -> {
                if (ticks == 18 || ticks == 34 || ticks == 50 || (actor.phase() >= 3 && ticks == 66))
                    fireVoidCascade(level, actor, target, ticks);
                if (ticks >= 82) endAttack(actor, 105);
            }
            case ACTION_GRAVITY_WELL -> {
                if (ticks == 1) level.playSound(null, BlockPos.containing(target.position()),
                        net.minecraft.sounds.SoundEvents.RESPAWN_ANCHOR_DEPLETE.value(), net.minecraft.sounds.SoundSource.HOSTILE, 3.2F, 0.48F);
                if ((ticks & 3) == 0) applyGravityWell(level, actor, target, ticks);
                if (ticks == 58) {
                    Vec3 center = target.position().add(0.0D, 0.8D, 0.0D);
                    level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, center.x, center.y, center.z, 2, 0, 0, 0, 0);
                    eraseArea(level, actor.actorId(), center, 9.0D, 6.0D, 9.0D);
                }
                if (ticks >= 72) endAttack(actor, 118);
            }
            case ACTION_NULL_LATTICE -> {
                if (ticks == 8 || ticks == 30 || ticks == 52) fireNullLattice(level, actor, target, ticks);
                if (ticks >= 76) endAttack(actor, 96);
            }
            default -> endAttack(actor, 90);
        }
    }

    private static void endAttack(PrincessPresenceSavedData actor, int cooldown) {
        setAction(actor, ACTION_IDLE);
        actor.setCooldown(cooldown);
        actor.setProjectileCursor(0);
    }

    private static void applyAnnihilationBeam(ServerLevel level, PrincessPresenceSavedData actor, Vec3 origin, Vec3 direction) {
        Vec3 end = origin.add(direction.scale(BEAM_RANGE));
        BlockHitResult block = level.clip(new ClipContext(origin, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, null));
        double maxDistance = block.getType() == HitResult.Type.MISS ? BEAM_RANGE : origin.distanceTo(block.getLocation());
        Vec3 beamEnd = origin.add(direction.scale(maxDistance));
        // Exact beam intersection is checked against each loaded entity's real AABB.
        // This includes oversized/custom bosses which their centre point or vanilla-sized
        // broadphase would otherwise omit; the iteration is confined to loaded entities.
        for (Entity candidate : level.getAllEntities()) {
            if (candidate == null || candidate.isRemoved()
                    || (candidate instanceof ReconstructedKinEntity kin
                        && actor.actorId().equals(kin.getPrincessUuid()))) continue;
            if (PrincessCombat.isFriendlyActor(actor.actorId(), candidate)) continue;
            if (!intersectsPrincessBeam(candidate, origin, beamEnd, direction, maxDistance)) continue;
            if (BEAM_VICTIMS.add(candidate.getUUID())) {
                PrincessCombat.erase(candidate, actor.actorId(), true);
            }
        }
        int changed = 0;
        for (double distance = 5.0D; distance < maxDistance && changed < 10; distance += 4.5D) {
            BlockPos pos = BlockPos.containing(origin.add(direction.scale(distance)));
            if (reconfigureImpact(level, actor, pos, 1)) changed++;
        }
    }

    private static void eraseArea(ServerLevel level, UUID actorId, Vec3 center, double radiusX, double radiusY, double radiusZ) {
        level.playSound(null, BlockPos.containing(center), AliceMOD.PRINCESS_ERASURE.get(),
                net.minecraft.sounds.SoundSource.HOSTILE, 4.0F, 0.68F);
        AABB area = new AABB(center, center).inflate(radiusX, radiusY, radiusZ);
        for (Entity target : level.getEntities((Entity) null, area,
                entity -> entity != null && !PrincessCombat.isFriendlyActor(actorId, entity))) {
            PrincessCombat.erase(target, actorId, true);
        }
    }

    private static void fireVoidCascade(ServerLevel level, PrincessPresenceSavedData actor, LivingEntity target, int ticks) {
        Vec3 center = target.position().add(0.0D, 0.7D, 0.0D);
        int count = actor.phase() >= 3 ? 11 : 8;
        double rotation = ticks * 0.115D;
        for (int i = 0; i < count; i++) {
            double angle = rotation + i * Math.PI * 2.0D / count;
            double radius = 7.0D + (i % 3) * 3.2D;
            Vec3 start = center.add(Math.cos(angle) * radius, 30.0D + (i % 4) * 4.0D, Math.sin(angle) * radius);
            Vec3 aim = center.subtract(start).add(0.0D, -1.0D, 0.0D).normalize();
            spawnProjectile(level, actor.actorId(), start, aim.scale(1.25D + (i % 3) * 0.16D),
                    i % 2 == 0 ? 7 : 8, 1.15F + (i % 3) * 0.18F);
        }
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, center.x, center.y + 18.0D, center.z,
                44, 7.0D, 12.0D, 7.0D, 0.06D);
    }

    private static void applyGravityWell(ServerLevel level, PrincessPresenceSavedData actor, LivingEntity target, int ticks) {
        Vec3 center = target.position().add(0.0D, 1.0D, 0.0D);
        AABB search = new AABB(center, center).inflate(22.0D, 13.0D, 22.0D);
        for (LivingEntity victim : level.getEntitiesOfClass(LivingEntity.class, search,
                candidate -> candidate.isAlive() && !PrincessCombat.isFriendlyActor(actor.actorId(), candidate)
                        && !(candidate instanceof ServerPlayer player && NamelessRitualProtection.shouldProtect(player)))) {
            Vec3 delta = center.subtract(victim.position());
            double distance = Math.max(1.0D, delta.length());
            double pull = Mth.clamp(0.18D + (22.0D - Math.min(22.0D, distance)) * 0.018D, 0.18D, 0.56D);
            Vec3 velocity = victim.getDeltaMovement().scale(0.38D).add(delta.normalize().scale(pull));
            victim.setDeltaMovement(velocity.x, Math.max(-0.12D, Math.min(0.28D, velocity.y)), velocity.z);
            victim.hurtMarked = true;
        }
        if (ticks % 8 == 0) {
            level.sendParticles(ParticleTypes.PORTAL, center.x, center.y, center.z, 36,
                    8.0D, 4.0D, 8.0D, 0.07D);
        }
    }

    private static void fireNullLattice(ServerLevel level, PrincessPresenceSavedData actor, LivingEntity target, int ticks) {
        Vec3 center = target.position().add(0.0D, 1.0D, 0.0D);
        int rings = actor.phase() >= 3 ? 3 : 2;
        for (int ring = 0; ring < rings; ring++) {
            int count = 10 + ring * 4;
            double radius = 5.0D + ring * 5.5D;
            for (int i = 0; i < count; i++) {
                double angle = i * Math.PI * 2.0D / count + ticks * (ring % 2 == 0 ? 0.035D : -0.028D);
                Vec3 start = center.add(Math.cos(angle) * radius, 3.0D + ring * 2.2D, Math.sin(angle) * radius);
                Vec3 tangent = new Vec3(-Math.sin(angle) * 0.34D, (i % 3 - 1) * 0.06D, Math.cos(angle) * 0.34D);
                Vec3 toward = center.subtract(start).normalize().add(tangent).normalize();
                spawnProjectile(level, actor.actorId(), start, toward.scale(1.22D + ring * 0.14D),
                        (i + ring) % 3 == 0 ? 6 : (i + ring) % 3 == 1 ? 7 : 8,
                        0.78F + ring * 0.22F);
            }
        }
    }

    private static void fireElementalWave(ServerLevel level, PrincessPresenceSavedData actor, LivingEntity target, int wave) {
        int count = 8 + wave % 3 * 4;
        int style = wave % 9;
        Vec3 center = target.position().add(0.0D, 1.2D, 0.0D);
        for (int i = 0; i < count; i++) {
            double angle = Math.PI * 2.0D * i / count + wave * 0.29D;
            Vec3 start = actorPosition(actor).add(Math.cos(angle) * 5.0D, 2.5D + (i % 4) * 0.8D, Math.sin(angle) * 5.0D);
            Vec3 aim = center.subtract(start).normalize();
            if (style == 2) aim = aim.yRot((float) (Math.sin(i * 8.2D) * 0.20D));
            spawnProjectile(level, actor.actorId(), start, aim.scale(1.15D + (i % 4) * 0.08D), style, 1.0F);
        }
    }

    private static void fireSpiralVolley(ServerLevel level, PrincessPresenceSavedData actor, LivingEntity target, int ticks) {
        double base = ticks * 0.34D;
        for (int lane = 0; lane < 3; lane++) {
            double angle = base + lane * Math.PI * 2.0D / 3.0D;
            Vec3 start = actorPosition(actor).add(Math.cos(angle) * 3.4D,
                    2.4D + Math.sin(angle * 1.7D) * 0.7D, Math.sin(angle) * 3.4D);
            Vec3 toward = target.getEyePosition().subtract(start).normalize();
            Vec3 curve = toward.yRot((float) (Math.sin(angle) * 0.22D));
            spawnProjectile(level, actor.actorId(), start, curve.scale(1.45D), lane == 0 ? 6 : lane == 1 ? 7 : 8,
                    0.66F + lane * 0.18F);
        }
        actor.setProjectileCursor(actor.projectileCursor() + 3);
    }

    private static void fireMeteorPattern(ServerLevel level, PrincessPresenceSavedData actor, LivingEntity target, int ticks) {
        for (int i = 0; i < 5; i++) {
            double angle = Math.PI * 2.0D * i / 5.0D + ticks * 0.08D;
            double radius = 8.0D + i * 2.4D;
            Vec3 start = target.position().add(Math.cos(angle) * radius, 32.0D + i * 3.0D, Math.sin(angle) * radius);
            Vec3 aim = target.position().add(0.0D, 0.8D, 0.0D).subtract(start).normalize();
            spawnProjectile(level, actor.actorId(), start, aim.scale(1.45D), 8, 1.3F + i * 0.08F);
        }
    }

    private record ProjectileBudget(long tick, int count) { }
    private static final java.util.Map<UUID, ProjectileBudget> PROJECTILE_BUDGETS = new java.util.HashMap<>();

    private static void spawnProjectile(ServerLevel level, UUID actorId, Vec3 start, Vec3 velocity,
                                        int style, float scale) {
        if (level == null || actorId == null) return;
        long now = level.getGameTime();
        ProjectileBudget budget = PROJECTILE_BUDGETS.get(actorId);
        if (budget == null || budget.tick() != now) {
            int existing = level.getEntitiesOfClass(PrincessProjectileEntity.class,
                    actorBoxAt(start).inflate(160.0D), projectile -> actorId.equals(projectile.getOwnerActorId())).size();
            budget = new ProjectileBudget(now, existing);
        }
        if (budget.count() >= 96) { PROJECTILE_BUDGETS.put(actorId, budget); return; }
        PrincessProjectileEntity projectile = AliceMOD.PRINCESS_PROJECTILE.get().create(level);
        if (projectile == null) return;
        projectile.setPos(start.x, start.y, start.z);
        projectile.configure(actorId, style, scale);
        projectile.setDeltaMovement(velocity);
        if (level.addFreshEntity(projectile)) PROJECTILE_BUDGETS.put(actorId, new ProjectileBudget(now, budget.count() + 1));
        // Only the current actor is normally present; prune stale budgets defensively.
        if (PROJECTILE_BUDGETS.size() > 8) PROJECTILE_BUDGETS.entrySet().removeIf(entry -> now - entry.getValue().tick() > 40L);
    }

    private static AABB actorBoxAt(Vec3 point) {
        return new AABB(point.x - 1.0D, point.y - 1.0D, point.z - 1.0D,
                point.x + 1.0D, point.y + 1.0D, point.z + 1.0D);
    }

    private static void teleportAroundTarget(ServerLevel level, PrincessPresenceSavedData actor, LivingEntity target) {
        Vec3 backward = target.getLookAngle().scale(-1.0D);
        Vec3 candidate = target.position().add(backward.scale(13.0D)).add(0.0D, 7.0D, 0.0D);
        if (!level.hasChunkAt(BlockPos.containing(candidate))) return;
        setPosition(actor, candidate);
        setAim(actor, target.getEyePosition().subtract(candidate.add(0.0D, 2.25D, 0.0D)));
    }

    private static void createReconstructedKin(ServerLevel level, PrincessPresenceSavedData actor, Vec3 position, float yaw) {
        long count = level.getEntitiesOfClass(ReconstructedKinEntity.class, actorBox(actor).inflate(128.0D)).size();
        if (count >= MAX_ALLIES) return;
        ReconstructedKinEntity kin = AliceMOD.RECONSTRUCTED_KIN.get().create(level);
        if (kin == null) return;
        kin.setPrincessUuid(actor.actorId());
        kin.setPos(position.x, position.y, position.z);
        kin.setYRot(yaw);
        level.addFreshEntity(kin);
        level.playSound(null, BlockPos.containing(position), SoundEvents.RESPAWN_ANCHOR_DEPLETE.value(),
                net.minecraft.sounds.SoundSource.HOSTILE, 1.5F, 0.75F);
    }

    /**
     * Slowly seeds the sovereign territory with permanent-while-present landmark towers.
     * All world edits are journaled with their exact replacement state, so /archive restores
     * only blocks that still belong to the Princess and never overwrites later player edits.
     */
    private static void advanceTowerNetwork(ServerLevel level, PrincessPresenceSavedData actor) {
        if (level == null || actor == null || !actor.isPresent()) return;

        // The one colossal tower is a single client-rendered mesh anchor; it never edits terrain
        // and owns the only rotating crystals / tower aura. It is placed at the summoning site's
        // surface so the existing ring of smaller towers naturally surrounds it.
        ensureSovereignTower(level, actor);

        // These twenty existing block structures are retained as distant decorative landmarks.
        // They no longer create craters, orbit shards, crystal anchors, or per-tower buffs.
        if (actor.towerPositions().size() < MAX_TOWER_COUNT && actor.logicalTick() >= actor.nextTowerTick()) {
            PrincessTerrainSavedData terrain = PrincessTerrainSavedData.get(level);
            if (terrain.ownerEntryCount(actor.actorId()) >= MAX_SAVED_BLOCKS_PER_ACTOR - MAX_TOWER_RESERVED_BLOCKS) {
                actor.deferTowerSpawn(1200L);
            } else {
                BlockPos site = findTowerSite(level, actor);
                if (site == null) {
                    actor.deferTowerSpawn(100L);
                } else if (buildPrincessTower(level, actor, site)) {
                    actor.registerTower(site);
                    level.playSound(null, site, net.minecraft.sounds.SoundEvents.RESPAWN_ANCHOR_CHARGE,
                            net.minecraft.sounds.SoundSource.AMBIENT, 5.0F, 0.48F + RANDOM.nextFloat() * 0.12F);
                    level.playSound(null, site, net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                            net.minecraft.sounds.SoundSource.AMBIENT, 3.0F, 0.54F);
                } else {
                    actor.deferTowerSpawn(100L);
                }
            }
        }
        if (actor.logicalTick() % 40L == 0L) applySovereignTowerEffects(level, actor);
    }

    /** One stable central site, with small offsets only when the summoning block is obstructed. */
    private static BlockPos findSovereignTowerSite(ServerLevel level, PrincessPresenceSavedData actor) {
        double ox = actor.domainOriginX(), oz = actor.domainOriginZ();
        int[][] offsets = {
                {0,0}, {18,0}, {0,18}, {-18,0}, {0,-18},
                {26,12}, {-26,12}, {-26,-12}, {26,-12},
                {12,26}, {-12,26}, {-12,-26}, {12,-26}
        };
        for (int[] offset : offsets) {
            int x = Mth.floor(ox) + offset[0];
            int z = Mth.floor(oz) + offset[1];
            BlockPos probe = new BlockPos(x, level.getMinBuildHeight(), z);
            if (!level.hasChunkAt(probe)) continue;
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (surfaceY <= level.getMinBuildHeight() + 2 || surfaceY >= level.getMaxBuildHeight() - 188) continue;
            BlockPos below = new BlockPos(x, surfaceY - 1, z);
            if (!level.hasChunkAt(below) || level.getBlockEntity(below) != null
                    || !level.getFluidState(new BlockPos(x, surfaceY, z)).isEmpty()) continue;
            BlockState floor = level.getBlockState(below);
            if (!floor.isSolidRender(level, below) || !isNaturalTerrain(level, floor, below)) continue;

            boolean spaced = true;
            for (BlockPos decorative : actor.towerPositions()) {
                long dx = (long)decorative.getX() - x;
                long dz = (long)decorative.getZ() - z;
                if (dx * dx + dz * dz < DECORATIVE_TO_SOVEREIGN_TOWER_SPACING
                        * DECORATIVE_TO_SOVEREIGN_TOWER_SPACING) { spaced = false; break; }
            }
            if (!spaced) continue;
            return new BlockPos(x, surfaceY, z).immutable();
        }
        return null;
    }

    private static void ensureSovereignTower(ServerLevel level, PrincessPresenceSavedData actor) {
        if (actor.logicalTick() < actor.nextSovereignTowerTick()) return;
        BlockPos site = actor.sovereignTowerPosition();
        if (site == null) {
            site = findSovereignTowerSite(level, actor);
            if (site == null) { actor.deferSovereignTowerSpawn(200L); return; }
        }
        if (!level.hasChunkAt(site)) { actor.deferSovereignTowerSpawn(200L); return; }
        AABB search = new AABB(site).inflate(30.0D, 196.0D, 30.0D);
        boolean exists = !level.getEntitiesOfClass(PrincessBlockShardEntity.class, search,
                entity -> entity.isGiantTowerAnchor() && actor.actorId().equals(entity.getOwnerActorId())).isEmpty();
        if (!exists) {
            PrincessBlockShardEntity tower = AliceMOD.PRINCESS_BLOCK_SHARD.get().create(level);
            if (tower == null) { actor.deferSovereignTowerSpawn(200L); return; }
            tower.configureGiantTowerAnchor(actor.actorId(), new Vec3(site.getX() + 0.5D, site.getY(), site.getZ() + 0.5D));
            if (!level.addFreshEntity(tower)) { actor.deferSovereignTowerSpawn(200L); return; }
            level.playSound(null, site, SoundEvents.WITHER_SPAWN, net.minecraft.sounds.SoundSource.AMBIENT, 5.0F, 0.42F);
            level.playSound(null, site, SoundEvents.RESPAWN_ANCHOR_CHARGE, net.minecraft.sounds.SoundSource.AMBIENT, 4.0F, 0.38F);
        }
        if (actor.sovereignTowerPosition() == null) actor.registerSovereignTower(site);
        else actor.deferSovereignTowerSpawn(200L);
    }

    private static final double MIN_TOWER_SEPARATION = 80.0D;

    private static BlockPos findTowerSite(ServerLevel level, PrincessPresenceSavedData actor) {
        // Five concentric rings spread twenty massive landmarks across the sovereign territory.
        // Each ring uses a count chosen to keep its arc distance close to (or above) 80 blocks.
        final int[] ringSpokes = {5, 8, 11, 14, 17};
        final int[] ringRadii = {76, 112, 150, 190, 230};
        double originX = actor.domainOriginX();
        double originZ = actor.domainOriginZ();
        for (int ring = 0; ring < ringRadii.length; ring++) {
            int spokes = ringSpokes[ring];
            int radius = ringRadii[ring];
            for (int spoke = 0; spoke < spokes; spoke++) {
                double angle = (spoke + ring * 0.38196601125D) * (Math.PI * 2.0D / spokes)
                        + ring * 0.1732050807D;
                int x = Mth.floor(originX + Math.cos(angle) * radius);
                int z = Mth.floor(originZ + Math.sin(angle) * radius);
                BlockPos chunkProbe = new BlockPos(x, level.getMinBuildHeight(), z);
                if (!level.hasChunkAt(chunkProbe)) continue;
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                if (y < level.getMinBuildHeight() + 4 || y > level.getMaxBuildHeight() - 56) continue;
                BlockPos base = new BlockPos(x, y, z);
                if (!level.hasChunkAt(base.offset(4, 0, 4)) || !level.hasChunkAt(base.offset(-4, 0, -4))) continue;
                BlockState floor = level.getBlockState(base.below());
                if (!floor.isSolidRender(level, base.below()) || !isNaturalTerrain(level, floor, base.below())
                        || level.getBlockEntity(base.below()) != null || !level.getFluidState(base).isEmpty()) continue;

                boolean separated = true;
                BlockPos sovereignTower = actor.sovereignTowerPosition();
                if (sovereignTower != null) {
                    long sdx = (long)sovereignTower.getX() - base.getX();
                    long sdz = (long)sovereignTower.getZ() - base.getZ();
                    if (sdx * sdx + sdz * sdz < DECORATIVE_TO_SOVEREIGN_TOWER_SPACING
                            * DECORATIVE_TO_SOVEREIGN_TOWER_SPACING) separated = false;
                }
                for (BlockPos existing : actor.towerPositions()) {
                    long dx = (long) existing.getX() - base.getX();
                    long dz = (long) existing.getZ() - base.getZ();
                    if (dx * dx + dz * dz < MIN_TOWER_SEPARATION * MIN_TOWER_SEPARATION) {
                        separated = false;
                        break;
                    }
                }
                if (!separated) continue;
                // Do not force-load chunks. The four footprint corners and full vertical shaft
                // must already be available to the server before any placement is attempted.
                if (!level.hasChunkAt(base.offset(4, 48, 4)) || !level.hasChunkAt(base.offset(-4, 48, -4))
                        || !level.hasChunkAt(base.offset(4, 48, -4)) || !level.hasChunkAt(base.offset(-4, 48, 4))) continue;
                if (!isTowerSiteClear(level, base)) continue;
                return base.immutable();
            }
        }
        return null;
    }

    /** Refuse to build through player structures, block entities, trees, or protected terrain. */
    private static boolean isTowerSiteClear(ServerLevel level, BlockPos base) {
        PrincessTerrainSavedData terrain = PrincessTerrainSavedData.get(level);
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
            for (int dy = 0; dy <= 50; dy++) {
                BlockPos pos = base.offset(dx, dy, dz);
                if (!level.hasChunkAt(pos) || terrain.isPlayerPlaced(pos) || level.getBlockEntity(pos) != null) return false;
                BlockState state = level.getBlockState(pos);
                if (!state.isAir() && !isNaturalTerrain(level, state, pos)) return false;
            }
        }
        // No crater or terrain halo is reserved: these structures are decorative props only.
        return true;
    }

    private static boolean buildPrincessTower(ServerLevel level, PrincessPresenceSavedData actor, BlockPos base) {
        PrincessTerrainSavedData terrain = PrincessTerrainSavedData.get(level);
        // Reserve enough journal capacity for this decorative block landmark. Never leave a
        // half-written tower merely because the world ownership ledger reached its cap.
        if (terrain.ownerEntryCount(actor.actorId()) >= MAX_SAVED_BLOCKS_PER_ACTOR - MAX_TOWER_RESERVED_BLOCKS) return false;
        int placed = 0;
        int bx = base.getX(), by = base.getY(), bz = base.getZ();

        // A broad fractured plinth with a vanilla deepslate/blackstone block-model language.
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
            int edge = Math.max(Math.abs(dx), Math.abs(dz));
            if (edge == 4 || (Math.abs(dx) <= 2 && Math.abs(dz) <= 2)) {
                BlockState state = (edge == 4 && ((dx + dz) & 1) == 0)
                        ? Blocks.CRYING_OBSIDIAN.defaultBlockState()
                        : Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState();
                if (placeTowerBlock(level, terrain, actor, base.offset(dx, 0, dz), state)) placed++;
            }
        }

        // Four segmented dark pylons rise around a hollow stained-glass core. These props
        // intentionally carry no animated crystals or sovereign tower effects.
        int[][] pillars = {{-3,-3},{-3,3},{3,-3},{3,3}};
        for (int y = 1; y <= 38; y++) {
            for (int[] pillar : pillars) {
                BlockState state = (y % 4 == 0) ? Blocks.CRYING_OBSIDIAN.defaultBlockState()
                        : Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState();
                if (placeTowerBlock(level, terrain, actor, new BlockPos(bx + pillar[0], by + y, bz + pillar[1]), state)) placed++;
            }
            if (y <= 34) {
                BlockState core = (y % 5 == 0) ? Blocks.CRYING_OBSIDIAN.defaultBlockState()
                        : Blocks.PURPLE_STAINED_GLASS.defaultBlockState();
                if (placeTowerBlock(level, terrain, actor, new BlockPos(bx, by + y, bz), core)) placed++;
                if (y % 3 == 0) {
                    for (Direction direction : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
                        BlockPos vein = base.above(y).relative(direction, 1);
                        if (placeTowerBlock(level, terrain, actor, vein, Blocks.PURPLE_STAINED_GLASS.defaultBlockState())) placed++;
                    }
                }
            }
            if (y % 8 == 0) {
                for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != 4) continue;
                    BlockState rim = ((dx + dz + y) & 1) == 0
                            ? Blocks.CRYING_OBSIDIAN.defaultBlockState() : Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState();
                    if (placeTowerBlock(level, terrain, actor, new BlockPos(bx + dx, by + y, bz + dz), rim)) placed++;
                }
                if (placeTowerBlock(level, terrain, actor, new BlockPos(bx, by + y, bz), Blocks.CRYING_OBSIDIAN.defaultBlockState())) placed++;
            }
        }

        // Small crown platform only. The special animated crystals belong to the separate giant tower.
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            if (Math.max(Math.abs(dx), Math.abs(dz)) == 3 || (Math.abs(dx) <= 1 && Math.abs(dz) <= 1)) {
                if (placeTowerBlock(level, terrain, actor, new BlockPos(bx + dx, by + 39, bz + dz),
                        Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState())) placed++;
            }
        }
        for (int y = 40; y <= 49; y++) {
            BlockState core = (y % 3 == 0) ? Blocks.CRYING_OBSIDIAN.defaultBlockState()
                    : Blocks.PURPLE_STAINED_GLASS.defaultBlockState();
            if (placeTowerBlock(level, terrain, actor, new BlockPos(bx, by + y, bz), core)) placed++;
        }
        for (Direction direction : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            BlockState dark = Blocks.CRYING_OBSIDIAN.defaultBlockState();
            if (placeTowerBlock(level, terrain, actor, new BlockPos(bx, by + 44, bz).relative(direction, 1), dark)) placed++;
            if (placeTowerBlock(level, terrain, actor, new BlockPos(bx, by + 46, bz).relative(direction, 2),
                    Blocks.OBSIDIAN.defaultBlockState())) placed++;
        }
        if (placeTowerBlock(level, terrain, actor, new BlockPos(bx, by + 47, bz),
                Blocks.OBSIDIAN.defaultBlockState())) placed++;

        // Decorative landmark only. No orbiting rubble, crown crystal, particle aura, or buff
        // is attached here; those unique details belong exclusively to the central giant tower.
        return placed >= 400;
    }

    private static boolean placeTowerBlock(ServerLevel level, PrincessTerrainSavedData terrain,
                                           PrincessPresenceSavedData actor, BlockPos pos, BlockState replacement) {
        if (pos.getY() <= level.getMinBuildHeight() || pos.getY() >= level.getMaxBuildHeight() - 1 || !level.hasChunkAt(pos)) return false;
        if (level.getBlockEntity(pos) != null || terrain.isPlayerPlaced(pos)) return false;
        BlockState current = level.getBlockState(pos);
        if (current.equals(replacement)) return true;
        if (!current.isAir() && !isNaturalTerrain(level, current, pos)) return false;
        if (terrain.ownerEntryCount(actor.actorId()) >= MAX_SAVED_BLOCKS_PER_ACTOR) return false;
        if (!terrain.record(pos.immutable(), current, actor.actorId(), replacement)) return false;
        return level.setBlock(pos, replacement, 3);
    }

    /** Visual and allied effects are centered on the single monumental tower, never the small props. */
    private static void applySovereignTowerEffects(ServerLevel level, PrincessPresenceSavedData actor) {
        BlockPos tower = actor.sovereignTowerPosition();
        UUID owner = actor.actorId();
        if (tower == null || owner == null || !level.hasChunkAt(tower)) return;
        double x = tower.getX() + 0.5D, y = tower.getY(), z = tower.getZ() + 0.5D;
        long pulse = actor.logicalTick() / 40L;
        // Sparse, layered emissions let the client-rendered structure carry the visuals without
        // spawning dozens of independent ticking entities or particles at all twenty prop towers.
        level.sendParticles(ParticleTypes.END_ROD, x, y + 168.0D, z, 5, 1.2D, 2.4D, 1.2D, 0.012D);
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, x, y + 86.0D, z, 12, 5.0D, 24.0D, 5.0D, 0.018D);
        if ((pulse & 1L) == 0L) {
            level.sendParticles(new DustParticleOptions(new Vector3f(0.12F, 0.82F, 1.0F), 1.45F),
                    x, y + 42.0D, z, 8, 13.0D, 5.0D, 13.0D, 0.004D);
        }

        AABB kinRange = new AABB(x - 34.0D, y - 2.0D, z - 34.0D, x + 34.0D, y + 180.0D, z + 34.0D);
        for (ReconstructedKinEntity kin : level.getEntitiesOfClass(ReconstructedKinEntity.class, kinRange,
                candidate -> owner.equals(candidate.getPrincessUuid()) && candidate.isAlive())) {
            double dx = kin.getX() - x, dz = kin.getZ() - z;
            if (dx * dx + dz * dz > 28.0D * 28.0D || kin.getY() > y + 176.0D) continue;
            kin.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 70, 1, true, false, true));
            kin.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 70, 0, true, false, true));
            kin.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 70, 0, true, false, true));
            kin.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 70, 0, true, false, true));
            if (kin.getHealth() < kin.getMaxHealth() - 1.0F) kin.heal(10.0F);
        }
    }

    private static void reconstructRingStep(ServerLevel level, PrincessPresenceSavedData actor) {
        PrincessTerrainSavedData terrain = PrincessTerrainSavedData.get(level);
        if (terrain.ownerEntryCount(actor.actorId()) >= MAX_SAVED_BLOCKS_PER_ACTOR) return;
        int work = 0;
        int scanned = 0;
        int cursor = actor.terrainCursor();
        while (work < 3 && scanned < 96
                && terrain.ownerEntryCount(actor.actorId()) < MAX_SAVED_BLOCKS_PER_ACTOR) {
            int index = cursor++;
            scanned++;
            // The erosion front grows outward from the original summoning point for as long
            // as the Actor exists, eventually reaching almost the full 256-block domain.
            int maxRing = Math.min(224, 16 + (int) Math.min(208L, actor.logicalTick() / 80L));
            int ring = 4 + (index / 64) % Math.max(1, maxRing - 3);
            double angle = (index % 64) * (Math.PI * 2.0D / 64.0D) + actor.logicalTick() * 0.0025D;
            int x = Mth.floor(actor.domainOriginX() + Math.cos(angle) * ring);
            int z = Mth.floor(actor.domainOriginZ() + Math.sin(angle) * ring);
            if (!level.hasChunkAt(new BlockPos(x, level.getMinBuildHeight(), z))) continue;
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            int y = Math.max(level.getMinBuildHeight() + 1, surfaceY - 1);
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.hasChunkAt(pos)) continue;
            if (reconfigureImpact(level, actor, pos, 1)) work++;
            if (cursor > 16384) cursor = 0;
        }
        actor.setTerrainCursor(cursor);
    }

    private static boolean reconfigureImpact(ServerLevel level, PrincessPresenceSavedData actor, BlockPos pos, int radius) {
        PrincessTerrainSavedData terrain = PrincessTerrainSavedData.get(level);
        int changed = 0;
        for (BlockPos candidate : BlockPos.betweenClosed(pos.offset(-radius, -radius, -radius), pos.offset(radius, radius, radius))) {
            if (changed >= 10 || terrain.ownerEntryCount(actor.actorId()) >= MAX_SAVED_BLOCKS_PER_ACTOR) break;
            if (!level.hasChunkAt(candidate)) continue;
            BlockState state = level.getBlockState(candidate);
            if (state.isAir() || state.is(AliceMOD.PRINCESS_MATTER.get()) || level.getBlockEntity(candidate) != null) continue;
            if (terrain.isPlayerPlaced(candidate) || !isNaturalTerrain(level, state, candidate)) continue;
            if (!terrain.record(candidate.immutable(), state, actor.actorId())) continue;
            level.setBlock(candidate, AliceMOD.PRINCESS_MATTER.get().defaultBlockState(), 3);
            spawnBlockShard(level, actor, candidate, state);
            changed++;
        }
        return changed > 0;
    }

    private static void spawnBlockShard(ServerLevel level, PrincessPresenceSavedData actor, BlockPos pos, BlockState original) {
        if (actor.logicalTick() % 3L != 0L) return;
        if (level.getEntitiesOfClass(PrincessBlockShardEntity.class, actorBox(actor).inflate(104.0D)).size() >= 32) return;
        PrincessBlockShardEntity shard = AliceMOD.PRINCESS_BLOCK_SHARD.get().create(level);
        if (shard == null) return;
        shard.setPos(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D);
        shard.configure(original, 2.1F + RANDOM.nextFloat() * 2.8F);
        Vec3 outward = new Vec3(pos.getX() + 0.5D - actor.x(), 0.35D + RANDOM.nextDouble() * 0.36D,
                pos.getZ() + 0.5D - actor.z()).normalize();
        shard.setDeltaMovement(outward.scale(0.24D + RANDOM.nextDouble() * 0.18D));
        level.addFreshEntity(shard);
    }

    private static boolean isNaturalTerrain(ServerLevel level, BlockState state, BlockPos pos) {
        if (!state.isSolidRender(level, pos) || state.getDestroySpeed(level, pos) < 0.0F) return false;
        return state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE) || state.is(Blocks.DIRT)
                || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.ROOTED_DIRT)
                || state.is(Blocks.ANDESITE) || state.is(Blocks.DIORITE) || state.is(Blocks.GRANITE)
                || state.is(Blocks.COBBLESTONE) || state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.TUFF)
                || state.is(Blocks.CALCITE) || state.is(Blocks.SAND) || state.is(Blocks.RED_SAND)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.NETHERRACK) || state.is(Blocks.END_STONE);
    }

    public static void createReconstructedKinForTarget(ServerLevel level, UUID actorId, Vec3 position, float yaw) {
        if (alicemod$blockedForeignAuthorityMutation("NamelessPrincessAuthority.createReconstructedKinForTarget")) return;
        if (level == null || actorId == null || position == null || !isPresent(level, actorId)) return;
        PrincessPresenceSavedData actor = PrincessPresenceSavedData.get(level.getServer());
        if (actor.actorId() == null || !actor.actorId().equals(actorId)) return;
        createReconstructedKin(level, actor, position, yaw);
    }

    public static void reconfigureBlockImpact(ServerLevel level, UUID actorId, BlockPos pos, int radius) {
        if (alicemod$blockedForeignAuthorityMutation("NamelessPrincessAuthority.reconfigureBlockImpact")) return;
        if (level == null || actorId == null || pos == null || !isPresent(level, actorId)) return;
        PrincessPresenceSavedData actor = PrincessPresenceSavedData.get(level.getServer());
        reconfigureImpact(level, actor, pos, Math.max(1, Math.min(2, radius)));
    }

    public static boolean isPresent(ServerLevel level, UUID actorId) {
        if (level == null || actorId == null) return false;
        PrincessPresenceSavedData data = PrincessPresenceSavedData.get(level.getServer());
        return data.isPresent() && actorId.equals(data.actorId())
                && level.dimension().location().toString().equals(data.dimension());
    }

    /**
     * Closes the active Princess attack window when the existing integrated-world
     * reconstruction batch has been accepted. Launched projectiles remain untouched.
     */
    public static boolean pauseAttackForWorldReentry(MinecraftServer server, UUID actorId) {
        if (server == null || actorId == null || !server.isSameThread()) return false;
        PrincessPresenceSavedData actor = PrincessPresenceSavedData.get(server);
        if (!actor.isPresent() || !actorId.equals(actor.actorId())) return false;
        // Do not interrupt the dedicated arrival / reconstruction presentation.
        if (actor.introTicks() > 0) return false;

        int previousAction = actor.action();
        actor.setAction(ACTION_IDLE);
        actor.setActionTicks(0);
        actor.setTargetId(null);
        actor.setCooldown(Math.max(actor.cooldown(), 100));
        actor.setProjectileCursor(0);
        actor.markDirtyNow();

        SovereignActorRuntime runtime = SovereignActorRuntime.get();
        try {
            publishActor(runtime, actor);
            runtime.persistNow();
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] Princess Actor snapshot persistence failed during batch pause; level data remains dirty: owner={}",
                    actorId, failure);
        }
        AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] Princess attack window closed for one reconstruction batch: owner={} previousAction={} cooldown={}",
                actorId, previousAction, actor.cooldown());
        return true;
    }

    /** Includes active attack/arrival windows so reconstruction cannot cut off a later wave. */
    public static boolean isActionSequenceActive(ServerLevel level, UUID actorId) {
        if (!isPresent(level, actorId)) return false;
        PrincessPresenceSavedData data = PrincessPresenceSavedData.get(level.getServer());
        return data.introTicks() > 0 || data.action() != ACTION_IDLE;
    }

    public static LivingEntity currentTarget(ServerLevel level, UUID actorId) {
        if (!isPresent(level, actorId)) return null;
        PrincessPresenceSavedData data = PrincessPresenceSavedData.get(level.getServer());
        return data.targetId() == null ? null : findLiving(level, data.targetId());
    }

    public static Vec3 currentPosition(ServerLevel level, UUID actorId) {
        if (!isPresent(level, actorId)) return null;
        PrincessPresenceSavedData data = PrincessPresenceSavedData.get(level.getServer());
        return actorPosition(data);
    }

    /** Result of the creative command's server-authoritative manifestation request. */
    /**
     * Presence is deliberately separate from summon completion. PREPARING means the Actor
     * identity already exists but the 20-second arrival sequence and/or the first loaded-area
     * world-end preparation has not completed yet.
     */
    public enum ManifestationState { ABSENT, PREPARING, ACTIVE, DEFEATED, UNKNOWN }

    public static ManifestationState manifestationState(MinecraftServer server) {
        if (server == null || !server.isSameThread()) return ManifestationState.UNKNOWN;
        PrincessPresenceSavedData data = PrincessPresenceSavedData.get(server);
        if (!data.isPresent() || data.actorId() == null) return ManifestationState.ABSENT;
        if (data.isDefeated()) return ManifestationState.DEFEATED;
        if (data.introTicks() > 0 || !NamelessWorldEndController.isInitialRegionPrepared(data.actorId()))
            return ManifestationState.PREPARING;
        return ManifestationState.ACTIVE;
    }

    public record EstablishResult(UUID actorId, boolean alreadyPresent, String failureReason) {
        public boolean succeeded() { return actorId != null; }
    }

    /** Backward-compatible Actor-only entry point. */
    public static UUID establish(ServerLevel level, Vec3 position, float yaw) {
        return establishDetailed(level, position, yaw).actorId();
    }

    /**
     * Shared server-authoritative summon entry for the survival item and administrative
     * command. It validates the already-loaded location, reconciles a stale archive marker,
     * and reuses an existing live Actor rather than force-loading chunks or creating an Entity.
     */
    public static EstablishResult establishDetailed(ServerLevel level, Vec3 position, float yaw) {
        return establishDetailed(level, position, yaw, null);
    }

    /**
     * Guarded manifestation entry used by both the creative command and summon item.
     * AEGIS opens a server-thread transaction before either canonical store is changed,
     * then immediately checkpoints the verified SavedData/Actor pair after manifestation.
     */
    public static EstablishResult establishDetailed(ServerLevel level, Vec3 position, float yaw,
                                                     UUID requesterId) {
        if (alicemod$blockedForeignAuthorityMutation("NamelessPrincessAuthority.establishDetailed"))
            return new EstablishResult(null, false, "Ingress guard rejected a non-framework caller");
        if (level == null || position == null || level.getServer() == null)
            return new EstablishResult(null, false, "Server level or requested position is unavailable");
        if (!Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z))
            return new EstablishResult(null, false, "Requested position contains a non-finite coordinate");
        if (!Float.isFinite(yaw))
            return new EstablishResult(null, false, "Requested rotation is not finite");

        BlockPos spawnBlock = BlockPos.containing(position);
        if (spawnBlock.getY() < level.getMinBuildHeight() || spawnBlock.getY() >= level.getMaxBuildHeight())
            return new EstablishResult(null, false, "Requested position is outside the dimension build height");
        if (!level.getWorldBorder().isWithinBounds(spawnBlock))
            return new EstablishResult(null, false, "Requested position is outside the world border");
        if (!level.hasChunkAt(spawnBlock))
            return new EstablishResult(null, false, "The requested chunk is not already loaded");

        MinecraftServer server = level.getServer();
        if (!server.isSameThread())
            return new EstablishResult(null, false, "Princess manifestation must run on the authoritative server thread");
        java.util.UUID summonTicket = net.teramods.alicemod.sovereign.aegis.SovereignAegisEngine
                .beginPrincessSummon(server, level, position, yaw, requesterId);
        if (summonTicket == null)
            return new EstablishResult(null, false, "AEGIS summon transaction is busy or unavailable; retry the command");

        try {
            SovereignActorRuntime runtime = SovereignActorRuntime.get();
            if (!runtime.ensureRunningInline(actorStorePath(server))) {
                String reason = "Independent Actor runtime could not start: " + runtime.lastFailure();
                AliceMOD.LOGGER.error("Nameless Princess manifestation rejected: {}", reason);
                net.teramods.alicemod.sovereign.aegis.SovereignAegisEngine.abortPrincessSummon(
                        summonTicket, reason);
                return new EstablishResult(null, false, reason);
            }

            PrincessPresenceSavedData data = PrincessPresenceSavedData.get(server);
            // The independent store's SUSPENDED marker wins over stale level SavedData.
            // Reconciliation is bounded, uses only currently loaded dimensions, and does not
            // create an Entity or force-load a chunk.
            reconcileActorStore(server, data, runtime);
            if (data.isPresent() && data.actorId() != null) {
                publishActor(runtime, data);
                boolean mirrorPersisted = runtime.persistNow();
                if (!mirrorPersisted) {
                    AliceMOD.LOGGER.warn("Existing Nameless Princess Actor {} was reused, but its mirror could not be synchronously persisted: {}",
                            data.actorId(), runtime.lastFailure());
                }
                boolean protectedCommit = net.teramods.alicemod.sovereign.aegis.SovereignAegisEngine
                        .completePrincessSummon(summonTicket, server, data, runtime.snapshot(), mirrorPersisted);
                if (!protectedCommit) {
                    AliceMOD.LOGGER.warn("Existing Princess Actor {} remains authoritative; AEGIS marked the summon pipeline degraded",
                            data.actorId());
                }
                AliceMOD.LOGGER.info("Nameless Princess manifestation request reused active Actor {} in {}",
                        data.actorId(), data.dimension());
                return new EstablishResult(data.actorId(), true, "An Actor is already present in this world");
            }

            if (!data.establish(level, position.x, position.y, position.z, yaw)) {
                String reason = "SavedData refused to establish a new Actor (present=" + data.isPresent()
                        + ", actorId=" + data.actorId() + ")";
                AliceMOD.LOGGER.error("Nameless Princess manifestation rejected: {}", reason);
                net.teramods.alicemod.sovereign.aegis.SovereignAegisEngine.abortPrincessSummon(
                        summonTicket, reason);
                return new EstablishResult(null, false, reason);
            }
            publishActor(runtime, data);
            boolean mirrorPersisted = runtime.persistNow();
            if (!mirrorPersisted) {
                // Minecraft SavedData remains the world authority. Keep the Actor live and
                // report the secondary mirror problem without undoing the successful summon.
                AliceMOD.LOGGER.error("Nameless Princess Actor {} was established but mirror persistence failed: {}",
                        data.actorId(), runtime.lastFailure());
            }
            boolean protectedCommit = net.teramods.alicemod.sovereign.aegis.SovereignAegisEngine
                    .completePrincessSummon(summonTicket, server, data, runtime.snapshot(), mirrorPersisted);
            if (!protectedCommit) {
                // The live manifestation is retained; AEGIS status and the next startup/server
                // audit expose and retry persistence instead of silently deleting the Actor.
                AliceMOD.LOGGER.error("Nameless Princess Actor {} was established but its immediate AEGIS summon checkpoint is degraded",
                        data.actorId());
            }
            AliceMOD.LOGGER.info("Nameless Princess Actor {} established in {} at {}, {}, {}",
                    data.actorId(), data.dimension(), data.x(), data.y(), data.z());
            return new EstablishResult(data.actorId(), false, "");
        } catch (Throwable failure) {
            net.teramods.alicemod.sovereign.aegis.SovereignAegisEngine.abortPrincessSummon(
                    summonTicket, failure.getClass().getSimpleName() + ":" + String.valueOf(failure.getMessage()));
            AliceMOD.LOGGER.error("Nameless Princess guarded manifestation failed", failure);
            return new EstablishResult(null, false, "Manifestation pipeline failed: "
                    + failure.getClass().getSimpleName());
        }
    }

    public static boolean archive(ServerLevel invokingLevel) {
        if (alicemod$blockedForeignAuthorityMutation("NamelessPrincessAuthority.archive")) return false;
        if (invokingLevel == null) return false;
        MinecraftServer server = invokingLevel.getServer();
        SovereignActorRuntime runtime = SovereignActorRuntime.get();
        if (!runtime.ensureRunningInline(actorStorePath(server))) return false;
        PrincessPresenceSavedData data = PrincessPresenceSavedData.get(server);
        if (!data.isPresent() || data.actorId() == null) return false;
        // The 400-tick manifestation intro is one protected summon transaction. An
        // administrative archive request cannot tear it down before that presentation ends.
        if (data.introTicks() > 0 || data.blackArrivalIntro()) return false;
        UUID id = data.actorId();
        // Persist suspension to the independent Actor store first. A restart between
        // these two writes can never resurrect an explicitly archived Actor.
        publishActor(runtime, data);
        if (!runtime.suspend(id)) {
            AliceMOD.LOGGER.error("Could not persist Nameless Princess archive state: {}", runtime.lastFailure());
            return false;
        }
        ServerLevel actorLevel = resolveLevel(server, data.dimension());
        if (actorLevel != null) {
            try { PrincessTerrainSavedData.get(actorLevel).beginRestore(id, actorLevel); }
            catch (Throwable failure) { AliceMOD.LOGGER.error("Princess terrain restore was deferred", failure); }
        }
        boolean archived = data.archive();
        if (archived) {
            NamelessWorldEndController.stop(id);
            if (actorLevel != null) removeOwnedArtifacts(actorLevel, id, data);
            clearBossBar();
            BEAM_VICTIMS.clear();
        }
        return archived;
    }

    /**
     * The Princess projection follows the server-negotiated player view distance instead
     * of a smaller AliceMOD-only 144/256-block cutoff. Client-side effective render distance
     * remains authoritative for local rendering; this method only avoids under-sending the
     * projection to players whose server chunk view legitimately reaches farther.
     * It does not force-load chunks or override server distance settings.
     */
    private static boolean isViewerInSovereignProjectionRange(ServerLevel level, ServerPlayer viewer,
                                                               double x, double y, double z) {
        if (level == null || viewer == null || viewer.isSpectator() || viewer.serverLevel() != level) return false;
        try {
            int chunkViewDistance = level.getServer().getPlayerList().getViewDistance();
            double viewRangeBlocks = (Math.max(2, Math.min(32, chunkViewDistance)) + 1.0D) * 16.0D;
            return viewer.distanceToSqr(x, y, z) <= viewRangeBlocks * viewRangeBlocks;
        } catch (Throwable unavailableViewDistance) {
            // Vanilla's common maximum used by this build remains the conservative fallback.
            return viewer.distanceToSqr(x, y, z) <= 256.0D * 256.0D;
        }
    }

    private static void emitModelProjection(ServerLevel level, PrincessPresenceSavedData actor) {
        // The particle payload carries only the renderer's compact action/state fields.
        // Intro state is sent separately so its flag cannot corrupt the encoded action ID.
        boolean firstArrivalPulse = actor.blackArrivalIntro();
        long encoded = (long)actor.action() * 1_000_000_000L
                + (long)actor.phase() * 100_000_000L
                + (long)Math.min(9_999, actor.actionTicks()) * 10_000L
                + Math.floorMod(actor.logicalTick(), 10_000L);
        boolean delivered = false;
        long cinematicAge = Math.max(0L, 400L - actor.introTicks());
        for (ServerPlayer viewer : level.players()) {
            if (!isViewerInSovereignProjectionRange(level, viewer, actor.x(), actor.y(), actor.z())) continue;
            level.sendParticles(viewer, AliceParticleTypes.NAMELESS_PRINCESS_MODEL.get(), true,
                    actor.x(), actor.y(), actor.z(), 0,
                    actor.yaw(), actor.pitch(), encoded, 1.0D);
            if (firstArrivalPulse) {
                // Server-authoritative one-shot: start the black overlay for every viewer
                // who receives the first model projection, not from a local render callback.
                delivered |= NetworkHandler.sendPrincessArrivalCinematic(
                        viewer, actor.actorId(), cinematicAge);
            } else {
                delivered = true;
            }
        }
        if (firstArrivalPulse && delivered) actor.consumeBlackArrivalIntroProjection();
    }
    private static boolean intersectsPrincessBeam(Entity target, Vec3 origin, Vec3 end,
                                                   Vec3 direction, double maxDistance) {
        try {
            AABB bounds = target.getBoundingBox();
            if (bounds != null && bounds.inflate(5.8D).clip(origin, end).isPresent()) return true;
        } catch (Throwable ignored) { }
        try {
            double width = Math.max(0.0D, target.getBbWidth());
            double height = Math.max(0.0D, target.getBbHeight());
            double radius = Math.max(5.8D, Math.min(128.0D, Math.max(width, height) * 0.55D));
            Vec3 center = target.position().add(0.0D, height * 0.5D, 0.0D);
            Vec3 delta = center.subtract(origin);
            double along = delta.dot(direction);
            return along >= 0.0D && along <= maxDistance
                    && delta.subtract(direction.scale(along)).lengthSqr() <= radius * radius;
        } catch (Throwable ignored) { return false; }
    }

}
