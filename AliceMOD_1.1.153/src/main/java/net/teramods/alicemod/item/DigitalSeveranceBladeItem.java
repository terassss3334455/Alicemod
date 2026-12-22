package net.teramods.alicemod.item;

import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.teramods.alicemod.client.DigitalSeveranceBladeSpriteRenderer;
import java.util.function.Consumer;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.network.AliceVfxPacket;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.NamelessRitualProtection;
import net.teramods.alicemod.sovereign.SovereignDigitalErasureService;
import net.teramods.alicemod.sovereign.SovereignModuleIsolation;
import net.teramods.alicemod.util.PrincessCombat;

/**
 * Separate module-severance weapon. Mode 0 removes one exact selected instance;
 * mode 1 seals the selected instance's owning JAR and purges its loaded entities.
 */
public final class DigitalSeveranceBladeItem extends SwordItem {
    private static final String MODE_TAG = "AliceMOD.DigitalSeveranceMode";
    private static final String LEGACY_MODULE_MODE_TAG = "AliceMOD.DigitalSeveranceModuleMode";
    private static final double RANGE = 64.0D;
    public static final int MODE_DIRECT_INSTANCE = 0;
    public static final int MODE_SELECTED_MODULE = 1;
    public static final int MODE_WORLD_MODULES = 2;

    public DigitalSeveranceBladeItem(Properties properties) {
        super(Tiers.NETHERITE, 32, -2.0F, properties);
    }

    private static final class SpriteRendererHolder {
        private static final DigitalSeveranceBladeSpriteRenderer INSTANCE = new DigitalSeveranceBladeSpriteRenderer();
    }

    /** Render the original 2D sword texture directly; no GeoItem/GeckoLib model is used. */
    @Override
    public void initializeClient(Consumer<IClientItemExtensions> consumer) {
        consumer.accept(new IClientItemExtensions() {
            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                return SpriteRendererHolder.INSTANCE;
            }
        });
    }

    public static int getMode(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return MODE_DIRECT_INSTANCE;
        var tag = stack.getOrCreateTag();
        if (!tag.contains(MODE_TAG)) {
            return tag.getBoolean(LEGACY_MODULE_MODE_TAG) ? MODE_SELECTED_MODULE : MODE_DIRECT_INSTANCE;
        }
        return Math.floorMod(tag.getInt(MODE_TAG), 3);
    }

    public static boolean isModuleMode(ItemStack stack) { return getMode(stack) == MODE_SELECTED_MODULE; }
    public static boolean isWorldMode(ItemStack stack) { return getMode(stack) == MODE_WORLD_MODULES; }

    /** Cycles exact instance -> selected JAR -> all discoverable world modules. */
    public static int cycleMode(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return MODE_DIRECT_INSTANCE;
        int next = (getMode(stack) + 1) % 3;
        stack.getOrCreateTag().putInt(MODE_TAG, next);
        stack.getOrCreateTag().remove(LEGACY_MODULE_MODE_TAG);
        return next;
    }

    /** Backwards compatibility for older packet callers. */
    public static boolean toggleMode(ItemStack stack) { return cycleMode(stack) == MODE_SELECTED_MODULE; }

    @Override
    public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        if (target == null || attacker == null || !(attacker.level() instanceof ServerLevel server)
                || target instanceof Player || target.isRemoved()
                || PrincessCombat.isFriendly(attacker, target)
                || NamelessAegisProtection.isDeathProtected(target)) return false;
        int mode = getMode(stack);
        int affected = switch (mode) {
            case MODE_SELECTED_MODULE -> SovereignModuleIsolation.sealFromSelectedEntity(
                    server, target, attacker.getUUID());
            case MODE_WORLD_MODULES -> SovereignModuleIsolation.sealAllLoadedModules(
                    server, attacker.getUUID());
            default -> SovereignDigitalErasureService.begin(
                    server, target, attacker.getUUID(), server.getGameTime()) ? 1 : 0;
        };
        boolean succeeded = affected > 0;
        if (succeeded) {
            playImpact(server, attacker, target.position().add(0.0D, target.getBbHeight() * 0.5D, 0.0D),
                    mode == MODE_DIRECT_INSTANCE ? 8.0F : 16.0F);
        }
        // A failed/excluded module selection must not silently fall back to ordinary damage.
        return succeeded;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level instanceof ServerLevel server && !level.isClientSide) {
            int mode = getMode(stack);
            if (mode == MODE_WORLD_MODULES) {
                int affected = SovereignModuleIsolation.sealAllLoadedModules(server, player.getUUID());
                Vec3 impact = player.position().add(0.0D, player.getBbHeight() * 0.5D, 0.0D);
                player.displayClientMessage(net.minecraft.network.chat.Component.literal(affected > 0
                        ? "ワールド内の識別可能な外部モジュールを封鎖した。" : "封鎖可能な外部モジュールが見つからない。"), true);
                playImpact(server, player, impact, 18.0F);
                player.getCooldowns().addCooldown(this, 240);
                if (affected > 0) stack.hurtAndBreak(3, player, p -> p.broadcastBreakEvent(hand));
                return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
            }
            Vec3 start = player.getEyePosition();
            Vec3 requestedEnd = start.add(player.getLookAngle().normalize().scale(RANGE));
            var blockHit = server.clip(new ClipContext(start, requestedEnd, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player));
            Vec3 end = blockHit.getType() == HitResult.Type.MISS ? requestedEnd : blockHit.getLocation();
            Entity selected = selectRayTarget(server, player, start, end);
            boolean moduleMode = mode == MODE_SELECTED_MODULE;
            int affected;
            Vec3 impact;
            if (selected == null) {
                affected = moduleMode
                        ? net.teramods.alicemod.sovereign.SovereignManagedErasureService.sealModuleAlongRay(
                                server, start, end, 1.5D, player.getUUID())
                        : net.teramods.alicemod.sovereign.SovereignManagedErasureService.beginAlongRay(
                                server, start, end, 1.5D, player.getUUID(), 1);
                impact = end;
                if (affected <= 0) {
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                            "対象Entityまたは登録済み管理Actorが見つからない。"), true);
                    player.getCooldowns().addCooldown(this, 10);
                    return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
                }
                player.displayClientMessage(net.minecraft.network.chat.Component.literal(moduleMode
                        ? "管理Actorの所有モジュールを封鎖した。" : "管理Actorを直接消去対象に登録した。"), true);
            } else {
                if (moduleMode) {
                    affected = SovereignModuleIsolation.sealFromSelectedEntity(server, selected, player.getUUID());
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                            affected > 0 ? "選択JARを封鎖し、ロード済み個体を消去対象に登録した。"
                                    : "この対象の所有JARを特定できないか、保護対象です。"), true);
                } else {
                    boolean started = SovereignDigitalErasureService.begin(
                            server, selected, player.getUUID(), server.getGameTime());
                    affected = started ? 1 : 0;
                }
                impact = selected.position().add(0.0D, selected.getBbHeight() * 0.5D, 0.0D);
            }
            playImpact(server, player, impact, moduleMode ? 13.0F : 8.0F);
            player.getCooldowns().addCooldown(this, moduleMode ? 120 : 30);
            if (affected > 0) stack.hurtAndBreak(moduleMode ? 2 : 1, player,
                    p -> p.broadcastBreakEvent(hand));
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    private static Entity selectRayTarget(ServerLevel level, Player player, Vec3 start, Vec3 end) {
        Entity selected = null;
        double nearest = Double.MAX_VALUE;
        for (Entity candidate : level.getAllEntities()) {
            if (candidate == null || candidate == player || candidate instanceof Player || candidate.isRemoved()
                    || PrincessCombat.isFriendly(player, candidate)
                    || NamelessAegisProtection.isDeathProtected(candidate)) continue;
            if (candidate instanceof net.minecraft.server.level.ServerPlayer other
                    && NamelessRitualProtection.shouldProtect(other)) continue;
            try {
                var hit = candidate.getBoundingBox().inflate(0.25D).clip(start, end);
                if (hit.isEmpty()) continue;
                double distance = start.distanceToSqr(hit.get());
                if (distance < nearest) { nearest = distance; selected = candidate; }
            } catch (Throwable ignored) { }
        }
        return selected;
    }

    private static void playImpact(ServerLevel level, LivingEntity wielder, Vec3 impact, float scale) {
        NetworkHandler.sendVfx(level, impact, 96.0D, new AliceVfxPacket(3,
                impact.x, impact.y, impact.z, 0.0D, 0.0D, 0.0D,
                scale, 0.0F, (int)(level.getGameTime() & 0x7fffffff)));
        NetworkHandler.sendVfx(level, impact, 96.0D, new AliceVfxPacket(6,
                wielder.getX(), wielder.getEyeY(), wielder.getZ(),
                impact.x, impact.y, impact.z, 1.9F, 0.0F, wielder.getId()));
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, impact.x, impact.y, impact.z,
                56, 0.8D, 0.8D, 0.8D, 0.06D);
        level.playSound(null, wielder.blockPosition(), SoundEvents.WITHER_SPAWN,
                SoundSource.PLAYERS, 1.7F, 0.68F);
    }
}
