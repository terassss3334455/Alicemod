package net.teramods.alicemod.client;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceAvatarEntity;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-only, never-added render object. The player's own RenderPlayerEvent is replaced with
 * this Alice Geo model; this proxy has no world registration, hitbox, ticking, or collision.
 */
public final class AlicePlayerRenderProxy {
    private static final Map<UUID, AliceAvatarEntity> PROXIES = new ConcurrentHashMap<>();
    private AlicePlayerRenderProxy() {}

    public static AliceAvatarEntity prepare(Player player, AliceAvatarEntity actionController, float partialTick) {
        return prepare(player, actionController, partialTick, false);
    }

    public static AliceAvatarEntity prepareDivine(Player player, float partialTick) {
        return prepare(player, null, partialTick, true);
    }

    private static AliceAvatarEntity prepare(Player player, AliceAvatarEntity actionController, float partialTick, boolean divineAppearance) {
        if (player == null || player.level() == null) return null;
        UUID id = player.getUUID();
        AliceAvatarEntity proxy = PROXIES.get(id);
        if (proxy == null || proxy.level() != player.level()) {
            if (proxy != null) proxy.discard();
            proxy = new AliceAvatarEntity(AliceMOD.ALICE_AVATAR.get(), player.level());
            proxy.setAvatarOwner(id);
            PROXIES.put(id, proxy);
        }
        proxy.setDivineAegisAppearance(divineAppearance);
        if (actionController != null) proxy.copyVisualStateFrom(actionController);
        else {
            proxy.copyVisualStateFrom(null);
            proxy.setVisualBattleMode(true);
        }
        net.teramods.alicemod.network.SovereignPlayerActorStatePacket actorState =
                ClientSovereignPlayerActorState.get(id);
        boolean actorMatchesWorld = actorState != null
                && actorState.dimension().equals(player.level().dimension().location().toString());
        proxy.setPos(actorMatchesWorld ? actorState.x() : player.getX(),
                actorMatchesWorld ? actorState.y() : player.getY(),
                actorMatchesWorld ? actorState.z() : player.getZ());

        // All transformed/divine player proxies prefer the server Actor snapshot when available.
        // One facing source only: the canonical Actor view yaw; otherwise use the player's
        // camera/view yaw. Do not mix movement body yaw and head yaw
        // with camera yaw, which caused opposing rotations.
        float viewYaw = actorMatchesWorld ? actorState.yaw() : player.getYRot();
        float viewPitch = actorMatchesWorld ? actorState.pitch() : player.getXRot();
        proxy.setYRot(viewYaw);
        proxy.setYBodyRot(viewYaw);
        proxy.setYHeadRot(viewYaw);
        proxy.setXRot(viewPitch);
        proxy.yRotO = actorMatchesWorld ? actorState.yaw() : player.yRotO;
        proxy.yBodyRotO = actorMatchesWorld ? actorState.yaw() : player.yRotO;
        proxy.yHeadRotO = actorMatchesWorld ? actorState.yaw() : player.yRotO;
        proxy.xRotO = actorMatchesWorld ? actorState.pitch() : player.xRotO;
        proxy.tickCount = player.tickCount;
        proxy.setDeltaMovement(actorMatchesWorld
                ? new net.minecraft.world.phys.Vec3(actorState.velocityX(), actorState.velocityY(), actorState.velocityZ())
                : player.getDeltaMovement());
        proxy.setOnGround(player.onGround());
        proxy.setSprinting(actorMatchesWorld ? actorState.sprinting() : player.isSprinting());
        proxy.setShiftKeyDown(actorMatchesWorld ? actorState.sneaking() : player.isShiftKeyDown());
        proxy.setPose(player.getPose());
        proxy.setOrderedToSit(false);
        proxy.setLeftHanded(player.getMainArm() == HumanoidArm.LEFT);
        proxy.setItemInHand(InteractionHand.MAIN_HAND, player.getMainHandItem().copy());
        proxy.setItemInHand(InteractionHand.OFF_HAND, player.getOffhandItem().copy());
        proxy.setItemSlot(EquipmentSlot.HEAD, player.getItemBySlot(EquipmentSlot.HEAD).copy());
        proxy.setItemSlot(EquipmentSlot.CHEST, player.getItemBySlot(EquipmentSlot.CHEST).copy());
        proxy.setItemSlot(EquipmentSlot.LEGS, player.getItemBySlot(EquipmentSlot.LEGS).copy());
        proxy.setItemSlot(EquipmentSlot.FEET, player.getItemBySlot(EquipmentSlot.FEET).copy());
        proxy.setNoAi(true);
        proxy.setNoGravity(true);
        proxy.noPhysics = true;
        proxy.setInvulnerable(true);
        return proxy;
    }

    public static void remove(UUID playerId) {
        if (playerId == null) return;
        AliceAvatarEntity proxy = PROXIES.remove(playerId);
        if (proxy != null) proxy.discard();
    }

    public static void clear() {
        for (AliceAvatarEntity proxy : PROXIES.values()) {
            try { proxy.discard(); } catch (RuntimeException ignored) { }
        }
        PROXIES.clear();
    }

    public static void retainOnly(java.util.Set<UUID> active) {
        PROXIES.keySet().removeIf(id -> {
            if (active.contains(id)) return false;
            AliceAvatarEntity proxy = PROXIES.get(id);
            if (proxy != null) {
                try { proxy.discard(); } catch (RuntimeException ignored) { }
            }
            return true;
        });
    }
}
