package net.teramods.alicemod.util;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceAttributes;
import net.teramods.alicemod.data.AliceData;
import net.teramods.alicemod.data.AliceStats;
import net.teramods.alicemod.entity.AliceAvatarEntity;
import net.teramods.alicemod.network.NetworkHandler;

import java.util.UUID;

/** Server-authoritative player-to-Alice transformation and stat snapshot handling. */
public final class AliceTransformationService {
    private static final String MODE = "aliceAvatarMode";
    private static final String ORIGINAL = "aliceAvatarOriginalAttributes";
    private static final String AVATAR_UUID = "aliceAvatarEntity";

    private AliceTransformationService() {}

    public static boolean isTransformed(Player player) {
        return player != null && player.getPersistentData().getCompound("AliceMOD").getBoolean(MODE);
    }

    private static CompoundTag data(Player player) {
        CompoundTag persistent = player.getPersistentData();
        if (!persistent.contains("AliceMOD", CompoundTag.TAG_COMPOUND)) persistent.put("AliceMOD", new CompoundTag());
        return persistent.getCompound("AliceMOD");
    }

    public static boolean activate(ServerPlayer player) {
        if (!AliceData.ownsAlice(player)) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.alicemod.avatar_requires_alice"));
            return false;
        }
        CompoundTag data = data(player);
        if (data.getBoolean(MODE)) return true;
        CompoundTag originals = new CompoundTag();
        storeAttribute(player, Attributes.MAX_HEALTH, "maxHealth", originals);
        storeAttribute(player, Attributes.ATTACK_DAMAGE, "attack", originals);
        storeAttribute(player, Attributes.MOVEMENT_SPEED, "movement", originals);
        storeAttribute(player, AliceAttributes.DEFENSE.get(), "defense", originals);
        storeAttribute(player, AliceAttributes.CRIT.get(), "crit", originals);
        storeAttribute(player, AliceAttributes.CRIT_DAMAGE.get(), "critDamage", originals);
        storeAttribute(player, AliceAttributes.DODGE.get(), "dodge", originals);
        data.put(ORIGINAL, originals);
        try {
            applyAliceAttributes(player);
            data.putBoolean(MODE, true);
            player.refreshDimensions();
            ensureAvatar(player);
        } catch (RuntimeException | LinkageError failure) {
            try { removeAvatar(player); } catch (RuntimeException | LinkageError ignored) { }
            try { restoreAttributes(player, originals); } catch (RuntimeException | LinkageError ignored) { }
            data.remove(MODE);
            data.remove(ORIGINAL);
            throw failure;
        }
        NetworkHandler.broadcastTransformation(player.getUUID(), true);
        player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.alicemod.avatar_activated"));
        return true;
    }

    public static void deactivate(ServerPlayer player, boolean notify) {
        CompoundTag data = data(player);
        if (!data.getBoolean(MODE)) return;
        restoreAttributes(player, data.getCompound(ORIGINAL));
        removeAvatar(player);
        data.remove(MODE);
        data.remove(ORIGINAL);
        data.remove(AVATAR_UUID);
        player.refreshDimensions();
        NetworkHandler.broadcastTransformation(player.getUUID(), false);
        if (notify) player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.alicemod.avatar_deactivated"));
    }

    public static void onLogin(ServerPlayer player) {
        if (!isTransformed(player)) return;
        if (!AliceData.ownsAlice(player)) {
            deactivate(player, false);
            return;
        }
        applyAliceAttributes(player);
        player.refreshDimensions();
        ensureAvatar(player);
        NetworkHandler.broadcastTransformation(player.getUUID(), true);
    }

    /** Called when leaving the server: remove the display entity but persist the transformation flag. */
    public static void onLogout(ServerPlayer player) {
        removeAvatar(player);
        NetworkHandler.broadcastTransformation(player.getUUID(), false);
    }

    /**
     * Death ends the visible form immediately, but keeps the saved original attribute
     * snapshot on the dead player until Forge creates the respawn clone.
     */
    public static void onDeath(ServerPlayer player) {
        if (!isTransformed(player)) return;
        removeAvatar(player);
        NetworkHandler.broadcastTransformation(player.getUUID(), false);
    }

    /** Restore pre-transformation base attributes on the new player created after death. */
    public static void restoreDeathClone(Player original, Player replacement) {
        if (original == null || replacement == null) return;
        CompoundTag oldData = original.getPersistentData().getCompound("AliceMOD");
        if (!oldData.getBoolean(MODE)) return;
        restoreAttribute(replacement, Attributes.MAX_HEALTH, "maxHealth", oldData.getCompound(ORIGINAL));
        restoreAttribute(replacement, Attributes.ATTACK_DAMAGE, "attack", oldData.getCompound(ORIGINAL));
        restoreAttribute(replacement, Attributes.MOVEMENT_SPEED, "movement", oldData.getCompound(ORIGINAL));
        restoreAttribute(replacement, AliceAttributes.DEFENSE.get(), "defense", oldData.getCompound(ORIGINAL));
        restoreAttribute(replacement, AliceAttributes.CRIT.get(), "crit", oldData.getCompound(ORIGINAL));
        restoreAttribute(replacement, AliceAttributes.CRIT_DAMAGE.get(), "critDamage", oldData.getCompound(ORIGINAL));
        restoreAttribute(replacement, AliceAttributes.DODGE.get(), "dodge", oldData.getCompound(ORIGINAL));
    }

    /** Reapply progression after a player upgrades Alice while already transformed. */
    public static void refreshAvatar(ServerPlayer player) {
        if (player == null || !isTransformed(player) || !AliceData.ownsAlice(player)) return;
        AliceAvatarEntity avatar = findAvatar(player);
        if (avatar != null) avatar.applyProgression(player);
    }

    public static void ensureAvatar(ServerPlayer player) {
        if (!isTransformed(player) || !AliceData.ownsAlice(player) || player.getServer() == null) return;
        CompoundTag data = data(player);
        if (data.hasUUID(AVATAR_UUID)) {
            UUID uuid = data.getUUID(AVATAR_UUID);
            for (ServerLevel level : player.getServer().getAllLevels()) {
                Entity existing = level.getEntity(uuid);
                if (existing instanceof AliceAvatarEntity avatar && avatar.isAlive()) {
                    if (avatar.level() == player.level()) {
                        avatar.applyProgression(player);
                        return;
                    }
                    avatar.discard();
                }
            }
        }
        AliceAvatarEntity avatar = new AliceAvatarEntity(AliceMOD.ALICE_AVATAR.get(), player.level());
        avatar.setAvatarOwner(player.getUUID());
        avatar.moveTo(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
        avatar.setNoAi(true);
        avatar.setNoGravity(true);
        avatar.noPhysics = true;
        avatar.setInvulnerable(true);
        avatar.setLeftHanded(player.getMainArm() == net.minecraft.world.entity.HumanoidArm.LEFT);
        avatar.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, player.getMainHandItem().copy());
        avatar.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, player.getOffhandItem().copy());
        avatar.applyProgression(player);
        if (player.serverLevel().addFreshEntity(avatar)) {
            data.putUUID(AVATAR_UUID, avatar.getUUID());
        } else {
            AliceMOD.LOGGER.error("Failed to spawn Alice player avatar for {}", player.getGameProfile().getName());
        }
    }

    public static boolean isCurrentAvatar(ServerPlayer player, UUID avatarId) {
        if (player == null || avatarId == null || !isTransformed(player)) return false;
        CompoundTag data = data(player);
        return data.hasUUID(AVATAR_UUID) && avatarId.equals(data.getUUID(AVATAR_UUID));
    }

    public static boolean triggerEx(ServerPlayer player) {
        AliceAvatarEntity avatar = findAvatar(player);
        if (avatar == null) return false;
        avatar.syncFromOwner(player);
        return avatar.triggerEx(player);
    }

    public static boolean triggerRanged(ServerPlayer player) {
        AliceAvatarEntity avatar = findAvatar(player);
        if (avatar == null) return false;
        avatar.syncFromOwner(player);
        return avatar.triggerRanged(player);
    }

    private static AliceAvatarEntity findAvatar(ServerPlayer player) {
        if (!isTransformed(player)) return null;
        CompoundTag data = data(player);
        if (!data.hasUUID(AVATAR_UUID)) {
            ensureAvatar(player);
            if (!data.hasUUID(AVATAR_UUID)) return null;
        }
        Entity entity = player.serverLevel().getEntity(data.getUUID(AVATAR_UUID));
        return entity instanceof AliceAvatarEntity avatar && avatar.isAlive() ? avatar : null;
    }

    private static void removeAvatar(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        CompoundTag data = data(player);
        if (!data.hasUUID(AVATAR_UUID)) return;
        UUID uuid = data.getUUID(AVATAR_UUID);
        for (ServerLevel level : player.getServer().getAllLevels()) {
            Entity entity = level.getEntity(uuid);
            if (entity instanceof AliceAvatarEntity) entity.discard();
        }
        data.remove(AVATAR_UUID);
    }

    private static void storeAttribute(Player player, Attribute attribute, String key, CompoundTag into) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance != null) into.putDouble(key, instance.getBaseValue());
    }

    private static void restoreAttribute(Player player, Attribute attribute, String key, CompoundTag originals) {
        if (originals.contains(key, CompoundTag.TAG_DOUBLE)) setAttribute(player, attribute, originals.getDouble(key));
    }

    private static void setAttribute(Player player, Attribute attribute, double value) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance != null && Double.isFinite(value)) instance.setBaseValue(Math.max(0.0D, value));
    }

    private static void applyAliceAttributes(ServerPlayer player) {
        double previousMax = Math.max(1.0D, player.getMaxHealth());
        float healthRatio = (float) Math.max(0.0D, Math.min(1.0D, player.getHealth() / previousMax));
        AliceStats.Values stats = AliceStats.calculate(player);
        setAttribute(player, Attributes.MAX_HEALTH, Math.max(1.0D, stats.health()));
        setAttribute(player, Attributes.ATTACK_DAMAGE, Math.max(1.0D, stats.attack()));
        setAttribute(player, Attributes.MOVEMENT_SPEED, 0.29D);
        setAttribute(player, AliceAttributes.DEFENSE.get(), stats.defense());
        setAttribute(player, AliceAttributes.CRIT.get(), stats.crit());
        setAttribute(player, AliceAttributes.CRIT_DAMAGE.get(), stats.critDamage());
        setAttribute(player, AliceAttributes.DODGE.get(), stats.dodge());
        if (player.isAlive()) player.setHealth(Math.max(1.0F, Math.min(player.getMaxHealth(), player.getMaxHealth() * healthRatio)));
    }

    private static void restoreAttributes(Player player, CompoundTag originals) {
        if (originals == null) return;
        double previousMax = Math.max(1.0D, player.getMaxHealth());
        float healthRatio = (float) Math.max(0.0D, Math.min(1.0D, player.getHealth() / previousMax));
        restoreAttribute(player, Attributes.MAX_HEALTH, "maxHealth", originals);
        restoreAttribute(player, Attributes.ATTACK_DAMAGE, "attack", originals);
        restoreAttribute(player, Attributes.MOVEMENT_SPEED, "movement", originals);
        restoreAttribute(player, AliceAttributes.DEFENSE.get(), "defense", originals);
        restoreAttribute(player, AliceAttributes.CRIT.get(), "crit", originals);
        restoreAttribute(player, AliceAttributes.CRIT_DAMAGE.get(), "critDamage", originals);
        restoreAttribute(player, AliceAttributes.DODGE.get(), "dodge", originals);
        if (player.isAlive()) player.setHealth(Math.max(1.0F, Math.min(player.getMaxHealth(), player.getMaxHealth() * healthRatio)));
    }
}
