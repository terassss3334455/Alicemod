package net.teramods.alicemod.item;

import net.teramods.alicemod.AliceMOD;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.network.AliceVfxPacket;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.sovereign.NamelessRitualProtection;
import net.teramods.alicemod.sovereign.SovereignDigitalErasureService;
import net.teramods.alicemod.sovereign.SovereignDeletionRideService;
import net.teramods.alicemod.sovereign.SovereignManagedErasureService;
import net.teramods.alicemod.sovereign.SovereignWorldEntityErasureService;
import net.teramods.alicemod.sovereign.SovereignWorldReentryService;
import net.teramods.alicemod.sovereign.SovereignReentryPresentation;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.util.PrincessCombat;
import net.teramods.alicemod.uecs.UECS;

import java.util.List;

/** A single sovereign weapon combining terminal erasure, armour piercing and focused terrain severing. */
public final class NamelessSovereignBladeItem extends SwordItem {
    private static final double RANGE = 64.0D;
    private static final int MAX_BLOCKS_PER_SWEEP = 96;
    private static final int MAX_TARGETS_PER_SWEEP = 32;

    public NamelessSovereignBladeItem(Properties properties) {
        super(Tiers.NETHERITE, 22, -2.25F, properties);
    }

    private static final String MODE_TAG = "AliceMOD.SovereignBladeMode";
    private static final String LEGACY_DIRECT_MODE_TAG = "AliceMOD.SovereignBladeDirectMode";
    public static final int MODE_RAY_SWEEP = 0;
    public static final int MODE_DIRECT_TARGET = 1;
    public static final int MODE_WORLD_ENTITIES = 2;
    public static final int MODE_DELETE = 3;
    /** Isolated prototype: the blade owns HP, damage, terminal state and erasure. */
    public static final int MODE_INDEPENDENT_TRIAL = 4;

    public static int getMode(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return MODE_RAY_SWEEP;
        if (!stack.getOrCreateTag().contains(MODE_TAG)) {
            return stack.getOrCreateTag().getBoolean(LEGACY_DIRECT_MODE_TAG)
                    ? MODE_DIRECT_TARGET : MODE_RAY_SWEEP;
        }
        return Math.floorMod(stack.getOrCreateTag().getInt(MODE_TAG), 5);
    }

    public static boolean isDirectMode(ItemStack stack) { return getMode(stack) == MODE_DIRECT_TARGET; }
    public static boolean isWorldMode(ItemStack stack) { return getMode(stack) == MODE_WORLD_ENTITIES; }
    public static boolean isDeleteMode(ItemStack stack) { return getMode(stack) == MODE_DELETE; }
    public static boolean isIndependentTrialMode(ItemStack stack) { return getMode(stack) == MODE_INDEPENDENT_TRIAL; }

    public static String getModeName(ItemStack stack) {
        return switch (getMode(stack)) {
            case MODE_DIRECT_TARGET -> "直接指定";
            case MODE_WORLD_ENTITIES -> "全存在対象";
            case MODE_DELETE -> "削除";
            case MODE_INDEPENDENT_TRIAL -> "独立戦闘試作";
            default -> "斬撃走査";
        };
    }

    /** Cycles the four existing abilities plus the isolated independent combat prototype. */
    public static int cycleMode(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return MODE_RAY_SWEEP;
        int next = (getMode(stack) + 1) % 5;
        stack.getOrCreateTag().putInt(MODE_TAG, next);
        stack.getOrCreateTag().remove(LEGACY_DIRECT_MODE_TAG);
        return next;
    }

    /** Backwards-compatible method name for older packet callers. */
    public static boolean toggleDirectMode(ItemStack stack) {
        return cycleMode(stack) == MODE_DIRECT_TARGET;
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, level, tooltip, flag);
        tooltip.add(Component.literal("能力モード: " + getModeName(stack)));
        if (isDeleteMode(stack)) {
            tooltip.add(Component.literal("照準中の対象を雷状の非保存エンティティに乗せ、再構成時に保存対象から外す"));
            tooltip.add(Component.literal("シングルプレイ専用"));
        }
        if (isIndependentTrialMode(stack)) {
            tooltip.add(Component.literal("剣の力: 防御貫通・独自即死・即時完全消滅"));
            tooltip.add(Component.literal("剣独自のHP・ダメージ記録・死亡状態・専用ボスバーを使用"));
            tooltip.add(Component.literal("左クリック: 64ブロック以内の照準線上を最大32体まで貫通"));
            tooltip.add(Component.literal("通常HP・無敵フラグ・防御状態は書き換えない試作モード"));
        }
    }

    @Override public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        // Trial attacks are initiated by the client input packet and resolved by the
        // server-owned independent ray/HP system. Never fall through to vanilla hit damage.
        if (isIndependentTrialMode(stack)) return false;
        if (attacker.level() instanceof ServerLevel server && target != null && target.isAlive()) {
            if (isDeleteMode(stack)) {
                boolean started = SovereignDeletionRideService.begin(server, attacker, target);
                UECS.observeSovereignBladeAction(attacker, target, "main_hand", "DELETE_RIDE_MELEE_HIT",
                        started, 0, server.getGameTime());
            } else {
                // The original model remains visible for the opening frames, then the universal
                // procedural digital shell replaces vanilla/GeckoLib/custom model rendering.
                boolean started = SovereignDigitalErasureService.beginForWorldReentry(server, target,
                        attacker.getUUID(), server.getGameTime(),
                        net.teramods.alicemod.sovereign.SovereignReentryPresentation.SOVEREIGN_BLADE);
                if (started) requestBladeReentry(server, attacker, "sovereign-blade-melee-started");
                UECS.observeSovereignBladeAction(attacker, target, "main_hand", "MELEE_HIT",
                        started, 0, server.getGameTime());
            }
        }
        return super.hurtEnemy(stack, target, attacker);
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (isIndependentTrialMode(stack)) {
            // Right-click is intentionally inert in this prototype; left-click has its own C2S route.
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        if (level instanceof ServerLevel server && !level.isClientSide) {
            if (player.isShiftKeyDown() && !isDeleteMode(stack)) {
                int erased = performRadialErasure(server, player);
                if (erased > 0) requestBladeReentry(server, player, "sovereign-blade-radial-started");
                UECS.observeSovereignBladeAction(player, null, hand.name().toLowerCase(java.util.Locale.ROOT),
                        "SHIFT_RIGHT_CLICK_RADIUS_10", erased > 0, erased, server.getGameTime());
                Vec3 center = player.position().add(0.0D, player.getBbHeight() * 0.5D, 0.0D);
                NetworkHandler.sendVfx(server, center, 48.0D, new AliceVfxPacket(3,
                        center.x, center.y, center.z, 0.0D, 0.0D, 0.0D, 10.0F, 0.0F,
                        (int)(server.getGameTime() & 0x7fffffff)));
                level.playSound(null, player.blockPosition(), SoundEvents.WITHER_SPAWN,
                        SoundSource.PLAYERS, 1.6F, 0.82F);
                player.getCooldowns().addCooldown(this, 100);
                if (erased > 0) stack.hurtAndBreak(1, player, p -> p.broadcastBreakEvent(hand));
                return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
            }
            if (isDirectMode(stack)) {
                int erased = performDirectTargetErasure(server, player, hand);
                UECS.observeSovereignBladeAction(player, null, hand.name().toLowerCase(java.util.Locale.ROOT),
                        "DIRECT_TARGET_MODE", erased > 0, erased, server.getGameTime());
                player.getCooldowns().addCooldown(this, 30);
                if (erased > 0) stack.hurtAndBreak(1, player, p -> p.broadcastBreakEvent(hand));
                return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
            }
            if (isWorldMode(stack)) {
                int erased = performWorldErasure(server, player, hand);
                if (erased > 0) requestBladeReentry(server, player, "sovereign-blade-world-sweep-started");
                UECS.observeSovereignBladeAction(player, null, hand.name().toLowerCase(java.util.Locale.ROOT),
                        "WORLD_ALL_LOADED_ENTITIES", erased > 0, erased, server.getGameTime());
                Vec3 center = player.position().add(0.0D, player.getBbHeight() * 0.5D, 0.0D);
                NetworkHandler.sendVfx(server, center, 256.0D, new AliceVfxPacket(3,
                        center.x, center.y, center.z, 0.0D, 0.0D, 0.0D, 14.0F, 0.0F,
                        (int)(server.getGameTime() & 0x7fffffff)));
                server.playSound(null, player.blockPosition(), SoundEvents.WITHER_SPAWN,
                        SoundSource.PLAYERS, 2.0F, 0.62F);
                server.sendParticles(ParticleTypes.REVERSE_PORTAL, center.x, center.y, center.z,
                        96, 2.2D, 1.6D, 2.2D, 0.09D);
                player.getCooldowns().addCooldown(this, 200);
                if (erased > 0) stack.hurtAndBreak(2, player, p -> p.broadcastBreakEvent(hand));
                return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
            }
            if (isDeleteMode(stack)) {
                boolean started = SovereignDeletionRideService.beginFromLook(server, player);
                UECS.observeSovereignBladeAction(player, null, hand.name().toLowerCase(java.util.Locale.ROOT),
                        "DELETE_LIGHTNING_RIDE", started, started ? 1 : 0, server.getGameTime());
                player.getCooldowns().addCooldown(this, 40);
                if (started) stack.hurtAndBreak(1, player, p -> p.broadcastBreakEvent(hand));
                return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
            }
            Vec3 start = player.getEyePosition();
            Vec3 direction = player.getLookAngle().normalize();
            Vec3 end = start.add(direction.scale(RANGE));
            var blockHit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player));
            Vec3 visualEnd = blockHit.getType() == HitResult.Type.MISS ? end : blockHit.getLocation();

            int targets = 0;
            // Do not depend on the ordinary 7.5-block broadphase: some custom bosses use
            // oversized/custom bounds or are registered as a non-Living Entity. This is
            // a one-shot scan of the already-loaded server entity set, not a world/heap scan.
            for (Entity victim : server.getAllEntities()) {
                if (victim == null || victim == player || victim.isRemoved()) continue;
                // Every ordinary Entity implementation participates; custom managers that
                // do not expose an Entity register a SovereignManagedTargetAdapter.
                if (victim instanceof ServerPlayer other && NamelessRitualProtection.shouldProtect(other)) continue;
                if (victim instanceof Player || PrincessCombat.isFriendly(player, victim)
                        || NamelessAegisProtection.isDeathProtected(victim)) continue;
                if (!intersectsBladeRay(victim, start, end, direction)) continue;
                boolean started = SovereignDigitalErasureService.beginForWorldReentry(server, victim,
                        player.getUUID(), server.getGameTime(),
                        net.teramods.alicemod.sovereign.SovereignReentryPresentation.SOVEREIGN_BLADE);
                if (started) targets++;
                UECS.observeSovereignBladeAction(player, victim, hand.name().toLowerCase(java.util.Locale.ROOT),
                        "RAY_SWEEP_TARGET", started, 0, server.getGameTime());
                if (targets >= MAX_TARGETS_PER_SWEEP) break;
            }
            if (targets > 0) requestBladeReentry(server, player, "sovereign-blade-ray-sweep-started");

            // Sever solid terrain along the blade's ray. Block entities, bedrock and portal
            // infrastructure are intentionally exempt; no unrelated nearby blocks are swept.
            int broken = 0;
            int steps = Math.min(128, (int)Math.ceil(start.distanceTo(visualEnd) * 1.65D));
            java.util.HashSet<Long> visited = new java.util.HashSet<>();
            for (int i = 1; i <= steps && broken < MAX_BLOCKS_PER_SWEEP; i++) {
                double t = i / (double)steps;
                BlockPos pos = BlockPos.containing(start.lerp(visualEnd, t));
                if (!visited.add(pos.asLong()) || !server.hasChunkAt(pos) || level.getBlockEntity(pos) != null) continue;
                var state = level.getBlockState(pos);
                if (state.isAir() || state.getDestroySpeed(level, pos) < 0.0F
                        || state.is(net.minecraft.world.level.block.Blocks.BEDROCK)
                        || state.is(net.minecraft.world.level.block.Blocks.END_PORTAL)
                        || state.is(net.minecraft.world.level.block.Blocks.END_PORTAL_FRAME)
                        || state.is(net.minecraft.world.level.block.Blocks.BARRIER)
                        || state.is(net.minecraft.world.level.block.Blocks.COMMAND_BLOCK)
                        || state.is(net.minecraft.world.level.block.Blocks.CHAIN_COMMAND_BLOCK)
                        || state.is(net.minecraft.world.level.block.Blocks.REPEATING_COMMAND_BLOCK)
                        || state.is(net.minecraft.world.level.block.Blocks.STRUCTURE_BLOCK)) continue;
                if (level.destroyBlock(pos, false, player)) broken++;
            }

            UECS.observeSovereignBladeAction(player, null, hand.name().toLowerCase(java.util.Locale.ROOT),
                    "TERRAIN_SEVER", targets > 0, broken, server.getGameTime());
            NetworkHandler.sendVfx(server, start, 112.0D, new AliceVfxPacket(6,
                    start.x, start.y, start.z, visualEnd.x, visualEnd.y, visualEnd.z,
                    2.4F, 0.0F, player.getId()));
            NetworkHandler.sendVfx(server, visualEnd, 112.0D, new AliceVfxPacket(3,
                    visualEnd.x, visualEnd.y, visualEnd.z, 0.0D, 0.0D, 0.0D,
                    9.5F, 0.0F, (int)server.getGameTime()));
            level.playSound(null, player.blockPosition(), SoundEvents.WITHER_SPAWN,
                    SoundSource.PLAYERS, 2.0F, 0.72F);
            // Particle emission is a server-side API in 1.20.1; use the already-validated
            // ServerLevel reference instead of Level.sendParticles (which does not exist).
            server.sendParticles(ParticleTypes.REVERSE_PORTAL, visualEnd.x, visualEnd.y, visualEnd.z,
                    36, 1.2D, 1.2D, 1.2D, 0.08D);
            player.getCooldowns().addCooldown(this, 80);
            if (targets > 0 || broken > 0) stack.hurtAndBreak(1, player, p -> p.broadcastBreakEvent(hand));
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }
    /**
     * Starts a server-authoritative, tick-budgeted sweep over loaded non-player entities
     * across active dimensions. It does not freeze the world or edit saved entity files.
     */
    private static int performWorldErasure(ServerLevel origin, Player player, InteractionHand hand) {
        if (origin == null || player == null || origin.getServer() == null) return 0;
        int started = SovereignWorldEntityErasureService.begin(origin.getServer(), player);
        if (started > 0) requestBladeReentry(origin, player, "sovereign-blade-world-sweep-started");
        return started;
    }

    /** Opens the themed screen as soon as a blade erasure is accepted, not after target detachment. */
    private static void requestBladeReentry(ServerLevel level, Entity owner, String reason) {
        if (level == null || owner == null || level.getServer() == null || level.isClientSide) return;
        SovereignWorldReentryService.request(level, SovereignReentryPresentation.SOVEREIGN_BLADE,
                owner.getUUID(), reason);
    }

    /** One exact target selected by the camera ray; does not sever terrain or affect neighbours. */
    private static int performDirectTargetErasure(ServerLevel server, Player player, InteractionHand hand) {
        Vec3 start = player.getEyePosition();
        Vec3 direction = player.getLookAngle().normalize();
        Vec3 requestedEnd = start.add(direction.scale(RANGE));
        var blockHit = server.clip(new ClipContext(start, requestedEnd, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player));
        Vec3 end = blockHit.getType() == HitResult.Type.MISS ? requestedEnd : blockHit.getLocation();
        Entity selected = null;
        double nearest = Double.MAX_VALUE;
        for (Entity candidate : server.getAllEntities()) {
            if (candidate == null || candidate == player
                    || candidate instanceof Player || PrincessCombat.isFriendly(player, candidate)
                    || NamelessAegisProtection.isDeathProtected(candidate)) continue;
            boolean terminalButStillIndexed = candidate.isRemoved()
                    && net.teramods.alicemod.uecs.UecsEntityIntegrity.isTerminalRemovalFlagged(candidate)
                    && net.teramods.alicemod.uecs.UecsEntityIntegrity.isExactObjectStillIndexed(candidate, server);
            if (candidate.isRemoved() && !terminalButStillIndexed) continue;
            if (candidate instanceof ServerPlayer other && NamelessRitualProtection.shouldProtect(other)) continue;
            try {
                var intersection = candidate.getBoundingBox().inflate(0.18D).clip(start, end);
                if (intersection.isEmpty()) continue;
                double distance = start.distanceToSqr(intersection.get());
                if (distance < nearest) { nearest = distance; selected = candidate; }
            } catch (Throwable ignored) { }
        }
        int started = 0;
        if (selected != null) {
            net.teramods.alicemod.sovereign.SovereignReentryPresentation presentation =
                    net.teramods.alicemod.sovereign.SovereignReentryPresentation.SOVEREIGN_BLADE;
            boolean began = SovereignDigitalErasureService.beginForWorldReentry(server, selected,
                    player.getUUID(), server.getGameTime(), presentation);
            if (!began) began = SovereignDigitalErasureService.markForWorldReentry(selected, presentation);
            if (!began) began = net.teramods.alicemod.sovereign.SovereignErasureService
                    .markPendingForWorldReentry(selected, presentation, player.getUUID());
            if (!began && terminalIndexed(selected, server)) {
                // A terminal-but-indexed exact target is already logically erased. Re-open
                // the same save to rebuild its stale manager indexes instead of skipping it.
                net.teramods.alicemod.sovereign.SovereignErasureService.eraseEntity(selected, player.getUUID());
                began = net.teramods.alicemod.sovereign.SovereignErasureService
                        .markPendingForWorldReentry(selected, presentation, player.getUUID());
                if (!began) {
                    net.teramods.alicemod.sovereign.SovereignWorldReentryService.request(server,
                            presentation, player.getUUID(), "sovereign-blade-direct-terminal-index-recovery");
                    began = true;
                }
            }
            if (began) started = 1;
            AliceMOD.LOGGER.warn("[SOVEREIGN_BLADE_DIRECT] selected exact target: type={} uuid={} removed={} terminalIndexed={} accepted={}",
                    selected.getType(), selected.getUUID(), selected.isRemoved(), terminalIndexed(selected, server), began);
            UECS.observeSovereignBladeAction(player, selected, hand.name().toLowerCase(java.util.Locale.ROOT),
                    "DIRECT_EXACT_ENTITY", began, 0, server.getGameTime());
        }
        if (started == 0) {
            started += SovereignManagedErasureService.beginAlongRay(server, start, end, 1.5D,
                    player.getUUID(), 1,
                    SovereignReentryPresentation.SOVEREIGN_BLADE);
        }
        if (started > 0) requestBladeReentry(server, player, "sovereign-blade-direct-target-started");
        Vec3 impact = selected == null ? end : selected.position().add(0.0D, selected.getBbHeight() * 0.5D, 0.0D);
        NetworkHandler.sendVfx(server, impact, 80.0D, new AliceVfxPacket(3,
                impact.x, impact.y, impact.z, 0.0D, 0.0D, 0.0D, 7.0F, 0.0F,
                (int)(server.getGameTime() & 0x7fffffff)));
        server.sendParticles(ParticleTypes.REVERSE_PORTAL, impact.x, impact.y, impact.z,
                24, 0.65D, 0.65D, 0.65D, 0.04D);
        server.playSound(null, player.blockPosition(), SoundEvents.WITHER_SPAWN,
                SoundSource.PLAYERS, 1.35F, 0.92F);
        return started;
    }

    private static int performRadialErasure(ServerLevel server, Player player) {
        Vec3 center = player.position().add(0.0D, player.getBbHeight() * 0.5D, 0.0D);
        final double radius = 10.0D;
        int started = 0;
        final int maxTargets = 64;
        for (Entity victim : server.getAllEntities()) {
            if (started >= maxTargets) break;
            if (victim == null || victim == player || victim.isRemoved()
                    || victim.getBoundingBox().distanceToSqr(center) > radius * radius
                    || victim instanceof Player || PrincessCombat.isFriendly(player, victim)
                    || NamelessAegisProtection.isDeathProtected(victim)) continue;
            if (victim instanceof ServerPlayer other && NamelessRitualProtection.shouldProtect(other)) continue;
            boolean began = SovereignDigitalErasureService.beginForWorldReentry(server, victim,
                    player.getUUID(), server.getGameTime(),
                    net.teramods.alicemod.sovereign.SovereignReentryPresentation.SOVEREIGN_BLADE);
            if (began) started++;
            UECS.observeSovereignBladeAction(player, victim,
                    "main_hand", "SHIFT_RADIUS_TARGET", began, 0, server.getGameTime());
        }
        int managed = SovereignManagedErasureService.beginNearby(server, center, radius,
                player.getUUID(), Math.max(0, maxTargets - started),
                net.teramods.alicemod.sovereign.SovereignReentryPresentation.SOVEREIGN_BLADE);
        return started + managed;
    }

    private static boolean terminalIndexed(Entity target, ServerLevel level) {
        return target != null && level != null
                && net.teramods.alicemod.uecs.UecsEntityIntegrity.isTerminalRemovalFlagged(target)
                && net.teramods.alicemod.uecs.UecsEntityIntegrity.isExactObjectStillIndexed(target, level);
    }

    private static boolean intersectsBladeRay(Entity target, Vec3 start, Vec3 end, Vec3 direction) {
        try {
            AABB box = target.getBoundingBox();
            if (box != null && box.inflate(5.2D).clip(start, end).isPresent()) return true;
        } catch (Throwable ignored) { }
        // Fallback for a custom entity whose bounding box is malformed or unavailable.
        // The radius follows its reported dimensions, with a hard cap to keep targeting bounded.
        try {
            double height = Math.max(0.0D, target.getBbHeight());
            double width = Math.max(0.0D, target.getBbWidth());
            double radius = Math.max(5.2D, Math.min(128.0D, Math.max(height, width) * 0.55D));
            Vec3 center = target.position().add(0.0D, height * 0.5D, 0.0D);
            Vec3 delta = center.subtract(start);
            double along = delta.dot(direction);
            if (along < 0.0D || along > RANGE) return false;
            return delta.subtract(direction.scale(along)).lengthSqr() <= radius * radius;
        } catch (Throwable ignored) { return false; }
    }

}
