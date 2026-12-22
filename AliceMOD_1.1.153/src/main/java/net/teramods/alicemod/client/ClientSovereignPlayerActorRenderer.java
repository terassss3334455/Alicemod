package net.teramods.alicemod.client;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.LightTexture;
import net.teramods.alicemod.entity.AliceAvatarEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.SovereignPlayerActorStatePacket;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Renders connected remote Players from Actor snapshots without adding proxies to ClientLevel. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ClientSovereignPlayerActorRenderer {
    private static final Map<UUID, RemotePlayer> PROXIES = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> ACTION_TICKS = new ConcurrentHashMap<>();
    private ClientSovereignPlayerActorRenderer() { }

    @SubscribeEvent
    public static void renderActors(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null || minecraft.getConnection() == null) return;
        Vec3 camera = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();

        for (SovereignPlayerActorStatePacket state : ClientSovereignPlayerActorState.snapshot()) {
            if (!state.online() || state.playerId().equals(minecraft.player.getUUID())
                    || !state.dimension().equals(minecraft.level.dimension().location().toString())) continue;
            // If another component has already restored a real network Player, let vanilla's
            // RenderPlayerEvent path render it (including the divine wings).
            if (minecraft.level.getPlayerByUUID(state.playerId()) != null) continue;
            // Only Divine Aegis players are intentionally absent from ClientLevel. Ordinary
            // players must never be synthesized as remote render-only stand-ins.
            if (!state.divineMode()) continue;
            double dx = state.x() - camera.x;
            double dy = state.y() - camera.y;
            double dz = state.z() - camera.z;
            double actorViewRange = Math.max(2, minecraft.options.getEffectiveRenderDistance()) * 16.0D + 16.0D;
            if (dx * dx + dy * dy + dz * dz > actorViewRange * actorViewRange) continue;

            RemotePlayer proxy = proxyFor(minecraft, state);
            if (proxy == null) continue;
            apply(proxy, state);
            long previousActionTick = ACTION_TICKS.getOrDefault(state.playerId(), -1L);
            if (state.lastActionTick() > previousActionTick
                    && state.lastAction() != null && state.lastAction().startsWith("ATTACK")) {
                proxy.swing(InteractionHand.MAIN_HAND);
            }
            ACTION_TICKS.put(state.playerId(), Math.max(previousActionTick, state.lastActionTick()));
            poseStack.pushPose();
            try {
                // Divine players use the same Geo avatar renderer as local transformed
                // players. RenderPlayerEvent is not fired for these detached Actor proxies,
                // so route them explicitly and draw the wings in the same render pass.
                AliceAvatarEntity avatar = AlicePlayerRenderProxy.prepareDivine(proxy, event.getPartialTick());
                if (avatar != null) {
                    // Use the actual dispatcher path. Calling GeoEntityRenderer directly
                    // would omit vanilla's entity yaw/rotation transforms for remote Actors.
                    avatar.setActorRenderPass(true);
                    try {
                        minecraft.getEntityRenderDispatcher().render(avatar, dx, dy, dz,
                                state.yaw(), event.getPartialTick(), poseStack, buffers,
                                LightTexture.FULL_BRIGHT);
                    } finally {
                        avatar.setActorRenderPass(false);
                    }
                } else {
                    minecraft.getEntityRenderDispatcher().render(proxy, dx, dy, dz,
                            state.yaw(), event.getPartialTick(), poseStack, buffers,
                            LightTexture.FULL_BRIGHT);
                }
            } catch (RuntimeException | LinkageError failure) {
                AliceMOD.LOGGER.debug("Actor-backed remote player render skipped for {}: {}",
                        state.playerId(), failure.toString());
            } finally {
                poseStack.popPose();
            }
        }
    }

    private static RemotePlayer proxyFor(Minecraft minecraft, SovereignPlayerActorStatePacket state) {
        RemotePlayer existing = PROXIES.get(state.playerId());
        if (existing != null && existing.level() == minecraft.level) return existing;
        if (existing != null) {
            PROXIES.remove(state.playerId(), existing);
            try { existing.setRemoved(net.minecraft.world.entity.Entity.RemovalReason.DISCARDED); }
            catch (RuntimeException ignored) { }
        }
        PlayerInfo info = minecraft.getConnection().getPlayerInfo(state.playerId());
        GameProfile profile = info != null ? info.getProfile()
                : new GameProfile(state.playerId(), state.playerName() == null || state.playerName().isBlank()
                        ? "Actor" : state.playerName());
        try {
            RemotePlayer created = new RemotePlayer(minecraft.level, profile);
            PROXIES.put(state.playerId(), created);
            return created;
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.debug("Actor-backed RemotePlayer proxy could not be created for {}: {}",
                    state.playerId(), failure.toString());
            return null;
        }
    }

    private static void apply(RemotePlayer proxy, SovereignPlayerActorStatePacket state) {
        proxy.xo = proxy.getX(); proxy.yo = proxy.getY(); proxy.zo = proxy.getZ();
        proxy.yRotO = proxy.getYRot(); proxy.xRotO = proxy.getXRot();
        proxy.setPos(state.x(), state.y(), state.z());
        proxy.setDeltaMovement(state.velocityX(), state.velocityY(), state.velocityZ());
        proxy.setYRot(state.yaw()); proxy.setYBodyRot(state.yaw()); proxy.setYHeadRot(state.yaw());
        proxy.setXRot(state.pitch());
        proxy.setSprinting(state.sprinting());
        proxy.setShiftKeyDown(state.sneaking());
        proxy.setPose(state.sneaking() ? Pose.CROUCHING : Pose.STANDING);
        proxy.setItemInHand(InteractionHand.MAIN_HAND, state.mainHand() == null ? net.minecraft.world.item.ItemStack.EMPTY : state.mainHand().copy());
        proxy.setItemInHand(InteractionHand.OFF_HAND, state.offHand() == null ? net.minecraft.world.item.ItemStack.EMPTY : state.offHand().copy());
        proxy.setItemSlot(EquipmentSlot.HEAD, state.head() == null ? net.minecraft.world.item.ItemStack.EMPTY : state.head().copy());
        proxy.setItemSlot(EquipmentSlot.CHEST, state.chest() == null ? net.minecraft.world.item.ItemStack.EMPTY : state.chest().copy());
        proxy.setItemSlot(EquipmentSlot.LEGS, state.legs() == null ? net.minecraft.world.item.ItemStack.EMPTY : state.legs().copy());
        proxy.setItemSlot(EquipmentSlot.FEET, state.feet() == null ? net.minecraft.world.item.ItemStack.EMPTY : state.feet().copy());
        proxy.setNoGravity(true);
        proxy.noPhysics = true;
        proxy.setInvulnerable(true);
    }

    /** Tick visual-only remote proxies so their arm/leg/skin animations continue without ClientLevel registration. */
    public static void tickProxies() {
        for (RemotePlayer proxy : PROXIES.values()) {
            try { proxy.tick(); }
            catch (RuntimeException | LinkageError failure) {
                AliceMOD.LOGGER.debug("Actor remote-player visual tick skipped: {}", failure.toString());
            }
        }
    }

    /** Small collision bounds used by client-side Actor target selection. */
    public static AABB actorBounds(SovereignPlayerActorStatePacket state) {
        double half = 0.30D;
        double height = state.sneaking() ? 1.50D : 1.80D;
        return new AABB(state.x() - half, state.y(), state.z() - half,
                state.x() + half, state.y() + height, state.z() + half);
    }

    public static void remove(UUID id) {
        if (id == null) return;
        ACTION_TICKS.remove(id);
        RemotePlayer proxy = PROXIES.remove(id);
        if (proxy != null) {
            try { proxy.setRemoved(net.minecraft.world.entity.Entity.RemovalReason.DISCARDED); }
            catch (RuntimeException ignored) { }
        }
    }

    public static void clear() {
        for (RemotePlayer proxy : PROXIES.values()) {
            try { proxy.setRemoved(net.minecraft.world.entity.Entity.RemovalReason.DISCARDED); }
            catch (RuntimeException ignored) { }
        }
        PROXIES.clear();
        ACTION_TICKS.clear();
    }
}
