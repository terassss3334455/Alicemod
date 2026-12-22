package net.teramods.alicemod.sovereign;

import java.util.ArrayList;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.item.NamelessAegisChestplate;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.particle.AliceParticleTypes;
import net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate;
import net.teramods.alicemod.util.PrincessProjectileEntity;


/**
 * Server-authoritative divine state for a player wearing Nameless Aegis.
 * The real ServerPlayer and vanilla player model remain authoritative. Client rendering
 * adds the Divine Aegis mesh/crystal effects around that existing player model.
 */
public final class DivineAegisService {
    private static final String ROOT = "AliceMOD";
    private static final String MODE = "divineAegisMode";
    private static final String SKILL = "divineAegisSkill";
    private static final String PREV_MAYFLY = "divineAegisPrevMayfly";
    private static final String PREV_FLYING = "divineAegisPrevFlying";
    private static final String PREV_ABILITIES_INVULNERABLE = "divineAegisPrevAbilitiesInvulnerable";
    private static final String PREV_ENTITY_INVULNERABLE = "divineAegisPrevEntityInvulnerable";
    private static final String PREV_NO_GRAVITY = "divineAegisPrevNoGravity";
    private static final String PREV_FLY_SPEED = "divineAegisPrevFlySpeed";
    private static final float DIVINE_FLY_SPEED = 0.10F; // vanilla creative flight is 0.05F
    private static final String[] SKILL_NAMES = {
            "終焉光線", "虚無連弾", "断層流星", "零域崩落"
    };

    private DivineAegisService() { }

    private static boolean blockedExternalMutation(String operation) {
        return SovereignActorIngressGate.shouldBlock("divine-aegis", operation);
    }

    private static CompoundTag data(ServerPlayer player) {
        CompoundTag persistent = player.getPersistentData();
        if (!persistent.contains(ROOT, CompoundTag.TAG_COMPOUND)) persistent.put(ROOT, new CompoundTag());
        return persistent.getCompound(ROOT);
    }

    public static boolean isActive(net.minecraft.world.entity.player.Player player) {
        return player != null && player.getPersistentData().getCompound(ROOT).getBoolean(MODE);
    }

    public static int selectedSkill(net.minecraft.world.entity.player.Player player) {
        return player == null ? 0 : Math.max(0, Math.min(3,
                player.getPersistentData().getCompound(ROOT).getInt(SKILL)));
    }

    public static void toggle(ServerPlayer player) {
        if (blockedExternalMutation("DivineAegisService.toggle")) return;
        if (player == null || player.isRemoved()) return;
        if (isActive(player)) {
            deactivate(player, true);
            return;
        }
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if (chest.isEmpty() || !(chest.getItem() instanceof NamelessAegisChestplate)) {
            player.sendSystemMessage(Component.translatable("message.alicemod.divine_aegis_requires_chestplate"));
            return;
        }
        activate(player);
    }

    private static void activate(ServerPlayer player) {
        CompoundTag tag = data(player);
        if (tag.getBoolean(MODE)) return;
        var abilities = player.getAbilities();
        tag.putBoolean(PREV_MAYFLY, abilities.mayfly);
        tag.putBoolean(PREV_FLYING, abilities.flying);
        tag.putBoolean(PREV_ABILITIES_INVULNERABLE, abilities.invulnerable);
        tag.putBoolean(PREV_ENTITY_INVULNERABLE, player.isInvulnerable());
        tag.putBoolean(PREV_NO_GRAVITY, player.isNoGravity());
        tag.putFloat(PREV_FLY_SPEED, abilities.getFlyingSpeed());
        tag.putInt(SKILL, 0);
        tag.putBoolean(MODE, true);
        maintain(player);
        player.refreshDimensions();
        SovereignPlayerActorService.onDivineAegisChanged(player);
        NetworkHandler.broadcastDivineAegisState(player.getUUID(), true, 0);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_ACTIVATE,
                SoundSource.PLAYERS, 1.6F, 0.72F);
        player.serverLevel().sendParticles(AliceParticleTypes.CYAN_SHARD.get(), player.getX(), player.getY() + 1.0D,
                player.getZ(), 42, 0.65D, 0.9D, 0.65D, 0.12D);
        player.sendSystemMessage(Component.translatable("message.alicemod.divine_aegis_activated"));
    }

    public static void deactivate(ServerPlayer player, boolean notify) {
        if (blockedExternalMutation("DivineAegisService.deactivate")) return;
        if (player == null) return;
        CompoundTag tag = data(player);
        if (!tag.getBoolean(MODE)) return;
        var abilities = player.getAbilities();
        abilities.mayfly = tag.getBoolean(PREV_MAYFLY);
        abilities.flying = tag.getBoolean(PREV_FLYING) && abilities.mayfly;
        abilities.invulnerable = tag.getBoolean(PREV_ABILITIES_INVULNERABLE);
        abilities.setFlyingSpeed(tag.contains(PREV_FLY_SPEED, CompoundTag.TAG_FLOAT)
                ? tag.getFloat(PREV_FLY_SPEED) : 0.05F);
        player.setInvulnerable(tag.getBoolean(PREV_ENTITY_INVULNERABLE));
        player.setNoGravity(tag.getBoolean(PREV_NO_GRAVITY));
        tag.remove(MODE);
        tag.remove(SKILL);
        tag.remove(PREV_MAYFLY);
        tag.remove(PREV_FLYING);
        tag.remove(PREV_ABILITIES_INVULNERABLE);
        tag.remove(PREV_ENTITY_INVULNERABLE);
        tag.remove(PREV_NO_GRAVITY);
        tag.remove(PREV_FLY_SPEED);
        player.onUpdateAbilities();
        player.refreshDimensions();
        SovereignPlayerActorService.onDivineAegisChanged(player);
        NetworkHandler.broadcastDivineAegisState(player.getUUID(), false, 0);
        if (player.level() instanceof ServerLevel level) {
            level.playSound(null, player.blockPosition(), SoundEvents.BEACON_DEACTIVATE,
                    SoundSource.PLAYERS, 1.2F, 0.82F);
            level.sendParticles(AliceParticleTypes.VIOLET_ARC.get(), player.getX(), player.getY() + 1.0D,
                    player.getZ(), 24, 0.55D, 0.75D, 0.55D, 0.08D);
        }
        if (notify) player.sendSystemMessage(Component.translatable("message.alicemod.divine_aegis_deactivated"));
    }

    /** Re-applies divine invariants every server tick; external direct writes are repaired. */
    public static void tick(ServerPlayer player) {
        if (blockedExternalMutation("DivineAegisService.tick")) return;
        if (player == null || !isActive(player)) return;
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if (chest.isEmpty() || !(chest.getItem() instanceof NamelessAegisChestplate)) {
            deactivate(player, true);
            return;
        }
        maintain(player);
    }

    public static void onLogin(ServerPlayer player) {
        if (blockedExternalMutation("DivineAegisService.onLogin")) return;
        if (player == null) return;
        if (isActive(player)) {
            ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
            if (chest.isEmpty() || !(chest.getItem() instanceof NamelessAegisChestplate)) {
                deactivate(player, false);
            } else {
                maintain(player);
                NetworkHandler.broadcastDivineAegisState(player.getUUID(), true, selectedSkill(player));
            }
        }
    }

    private static void maintain(ServerPlayer player) {
        var abilities = player.getAbilities();
        boolean changed = !abilities.mayfly || !abilities.invulnerable
                || Math.abs(abilities.getFlyingSpeed() - DIVINE_FLY_SPEED) > 0.0001F;
        abilities.mayfly = true;
        abilities.invulnerable = true;
        abilities.setFlyingSpeed(DIVINE_FLY_SPEED);
        if (!player.isInvulnerable()) player.setInvulnerable(true);
        boolean previousNoGravity = data(player).getBoolean(PREV_NO_GRAVITY);
        if (player.isNoGravity() != previousNoGravity) player.setNoGravity(previousNoGravity);
        if (changed) player.onUpdateAbilities();

        // Divine Aegis actively suppresses these status conditions every server tick.
        // This is intentional: the player remains a normal ServerPlayer, while these
        // specific survival/status values are continuously cleansed or replenished.
        if (player.getTicksFrozen() > 0) player.setTicksFrozen(0);
        if (player.isOnFire()) player.clearFire();
        if (player.getAirSupply() < 300) player.setAirSupply(300);
        if (player.getFoodData().getFoodLevel() < 20) player.getFoodData().setFoodLevel(20);
        for (MobEffectInstance effect : new ArrayList<>(player.getActiveEffects())) {
            player.removeEffect(effect.getEffect());
        }
    }

    public static void cycleSkill(ServerPlayer player) {
        if (blockedExternalMutation("DivineAegisService.cycleSkill")) return;
        if (player == null || !isActive(player)) return;
        CompoundTag tag = data(player);
        int next = (tag.getInt(SKILL) + 1) & 3;
        tag.putInt(SKILL, next);
        NetworkHandler.broadcastDivineAegisState(player.getUUID(), true, next);
        player.displayClientMessage(Component.translatable("message.alicemod.divine_aegis_skill", SKILL_NAMES[next]), true);
    }

    public static void castSkill(ServerPlayer player) {
        if (blockedExternalMutation("DivineAegisService.castSkill")) return;
        if (player == null || !isActive(player) || !(player.level() instanceof ServerLevel level)) return;
        int skill = selectedSkill(player);
        Vec3 actorPosition = SovereignPlayerActorService.actorPosition(player);
        Vec3 direction = SovereignPlayerActorService.actorLook(player);
        Vec3 right = direction.cross(new Vec3(0.0D, 1.0D, 0.0D)).normalize();
        if (right.lengthSqr() < 1.0E-5D) right = new Vec3(1.0D, 0.0D, 0.0D);
        Vec3 up = right.cross(direction).normalize();
        Vec3 origin = actorPosition.add(0.0D, player.getEyeHeight(), 0.0D).add(direction.scale(0.82D));

        switch (skill) {
            case 0 -> fire(level, player, origin, direction, 2, 3.4D, 2.5F);
            case 1 -> {
                for (int i = -3; i <= 3; i++) {
                    Vec3 aim = direction.add(right.scale(i * 0.075D)).add(up.scale(Math.abs(i) * -0.012D)).normalize();
                    fire(level, player, origin.add(right.scale(i * 0.075D)), aim, 5, 2.65D, 1.55F);
                }
            }
            case 2 -> {
                for (int i = -2; i <= 2; i++) {
                    Vec3 aim = direction.add(right.scale(i * 0.13D)).add(up.scale(0.10D + Math.abs(i) * 0.035D)).normalize();
                    fire(level, player, origin.add(right.scale(i * 0.12D)), aim, 6, 2.3D, 2.0F);
                }
            }
            default -> {
                for (int i = 0; i < 4; i++) {
                    double angle = Math.PI * 2.0D * i / 4.0D;
                    Vec3 aim = direction.add(right.scale(Math.cos(angle) * 0.16D))
                            .add(up.scale(Math.sin(angle) * 0.16D)).normalize();
                    fire(level, player, origin, aim, 8, 2.8D, 1.9F);
                }
            }
        }
        player.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        level.playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.BEACON_POWER_SELECT,
                net.minecraft.sounds.SoundSource.PLAYERS, 1.0F, 0.58F + level.random.nextFloat() * 0.16F);
    }

    private static void fire(ServerLevel level, ServerPlayer owner, Vec3 origin, Vec3 direction,
                             int style, double speed, float scale) {
        PrincessProjectileEntity projectile = new PrincessProjectileEntity(AliceMOD.PRINCESS_PROJECTILE.get(), level);
        projectile.configure(owner, style, scale);
        projectile.setPos(origin.x, origin.y, origin.z);
        projectile.setDeltaMovement(direction.normalize().scale(speed));
        level.addFreshEntity(projectile);
    }
}
