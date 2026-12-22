package net.teramods.alicemod.client;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.VideoSettingsScreen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;
import net.teramods.alicemod.entity.BinahEntity;
import net.teramods.alicemod.entity.BinahPart;
import net.teramods.alicemod.network.NetworkHandler;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraftforge.event.entity.EntityEvent;
import net.teramods.alicemod.entity.AliceAvatarEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import java.util.Optional;

@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ClientForgeEvents {
    private ClientForgeEvents() {}
    /** Draw the themed transition on top of vanilla connection/terrain screens without
     * cancelling their lifecycle or preventing WorldOpenFlows from starting the server. */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void renderSovereignReentryOverlay(ScreenEvent.Render.Post event) {
        SovereignHardReentryClient.renderOverlay(event.getScreen(), event.getGuiGraphics(),
                event.getMouseX(), event.getMouseY(), event.getPartialTick());
    }

    @SubscribeEvent public static void onVideoSettings(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof VideoSettingsScreen screen)) return;
        Button shader = Button.builder(shaderLabel(), button -> {
            AliceConfig.SHADERS_ENABLED.set(!AliceConfig.SHADERS_ENABLED.get());
            AliceShader.apply();
            button.setMessage(shaderLabel());
        }).bounds(screen.width / 2 - 100, screen.height - 54, 200, 20).build();
        event.addListener(shader);
    }
    /**
     * Player ray picking is inconsistent for Forge multipart PartEntity boxes (projectile collision
     * still sees them). Resolve the mesh-derived Binah parts against the actual camera ray, then let
     * the server independently validate the selected part and the wall/reach constraints.
     */
    @SubscribeEvent public static void prunePlayerActorVisualState(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ClientSovereignPlayerActorState.pruneDisconnected();
        }
    }

    /**
     * Divine Aegis no longer synthesizes remote player proxies. Every connected player remains
     * a real ClientLevel entity, so vanilla's normal targeting and swing path is authoritative.
     */
    @SubscribeEvent public static void onActorPlayerMelee(InputEvent.InteractionKeyMappingTriggered event) {
        // Intentionally not canceled: the real Player entity is handled by vanilla.
    }

    @SubscribeEvent public static void onBinahMelee(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack()) return;
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        var player = minecraft.player;
        var level = minecraft.level;
        if (player == null || level == null || minecraft.screen != null) return;

        double reach = Math.max(0.0D, player.getEntityReach());
        if (reach <= 0.0D) return;
        Vec3 start = player.getEyePosition();
        Vec3 end = start.add(player.getLookAngle().scale(reach));
        AABB rayBounds = new AABB(start, end).inflate(1.0D);
        // The boss anchor is far from the head and tail, so use the full model envelope for broad phase.
        AABB bossSearch = player.getBoundingBox().inflate(112.0D, 64.0D, 112.0D);
        BinahPart bestPart = null;
        int bestIndex = -1;
        Vec3 bestHit = null;
        double bestDistance = Double.POSITIVE_INFINITY;

        for (BinahEntity binah : level.getEntitiesOfClass(BinahEntity.class, bossSearch, Entity::isAlive)) {
            for (int i = 0; i < binah.getParts().length; i++) {
                if (!(binah.getParts()[i] instanceof BinahPart part) || !part.isPickable()) continue;
                AABB bounds = part.getBoundingBox();
                if (!bounds.intersects(rayBounds)) continue;
                Optional<Vec3> hit = bounds.inflate(0.055D).clip(start, end);
                if (hit.isEmpty()) continue;
                double distance = start.distanceToSqr(hit.get());
                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestPart = part;
                    bestIndex = i;
                    bestHit = hit.get();
                }
            }
        }
        if (bestPart == null || bestHit == null) return;

        BlockHitResult blockHit = level.clip(new ClipContext(start, end,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (blockHit.getType() != BlockHitResult.Type.MISS
                && start.distanceToSqr(blockHit.getLocation()) + 0.04D < bestDistance) return;

        // Never intercept a swing intended for another entity visibly standing in front of Binah.
        if (minecraft.hitResult instanceof EntityHitResult entityHit) {
            Entity crosshairEntity = entityHit.getEntity();
            boolean sameBinahParent = crosshairEntity == bestPart.getParent();
            if (!(crosshairEntity instanceof BinahPart) && !sameBinahParent
                    && start.distanceToSqr(entityHit.getLocation()) + 0.04D < bestDistance) return;
        }

        event.setSwingHand(true);
        event.setCanceled(true);
        NetworkHandler.sendBinahMelee(bestPart.getParent().getId(), bestIndex);
    }

    @SubscribeEvent public static void renderTransformedPlayerAsAlice(RenderPlayerEvent.Pre event) {
        var player = event.getEntity();
        if (!ClientAliceState.isTransformed(player.getUUID())) return;
        try {
            // The tracked entity is a non-physical server action controller only. The visible
            // model is a client-only proxy rendered inside the real player's render pass.
            AliceAvatarEntity controller = player.level().getEntitiesOfClass(AliceAvatarEntity.class,
                    player.getBoundingBox().inflate(16.0D), candidate -> candidate.isAvatarOwner(player))
                    .stream().findFirst().orElse(null);
            float partialTick = event.getPartialTick();
            float viewYaw = net.minecraft.util.Mth.rotLerp(partialTick, player.yRotO, player.getYRot());
            AliceAvatarEntity renderProxy = AlicePlayerRenderProxy.prepare(player, controller, partialTick);
            if (renderProxy == null) return;
            var renderer = net.minecraft.client.Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(renderProxy);
            if (!(renderer instanceof AliceAvatarRenderer aliceRenderer)) return;
            aliceRenderer.renderAsPlayer(renderProxy, viewYaw, partialTick,
                    event.getPoseStack(), event.getMultiBufferSource(), event.getPackedLight());
            // Cancel vanilla player/skin layers only after the complete Alice model has rendered.
            event.setCanceled(true);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("Alice player-model replacement failed; keeping vanilla player visible", failure);
        }
    }

    @SubscribeEvent public static void renderDivineAegisPresenceOnVanillaPlayer(RenderPlayerEvent.Post event) {
        Player player = event.getEntity();
        if (player == null || ClientAliceState.isTransformed(player.getUUID())) return;
        DivineAegisPresenceRenderer.renderForPlayer(player, event.getPartialTick(), event.getPoseStack(),
                event.getMultiBufferSource(), event.getPackedLight());
        DivineAegisWingRenderer.renderForPlayer(player, event.getPartialTick(), event.getPoseStack(),
                event.getMultiBufferSource(), event.getPackedLight());
    }

    // HUD filtering is centralized in SovereignModuleGuiOverlayGate. Keeping a second
    // CodeSource-based listener here caused some synthetic vanilla/Forge overlay lambdas
    // to be misclassified as foreign and silently removed during Divine Aegis.

    /** Keep the actual player collision box and camera eye point consistent with Alice's body. */
    @SubscribeEvent public static void resizeTransformedPlayer(EntityEvent.Size event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide || !player.isAddedToWorld()) return;
        if (!net.teramods.alicemod.util.AliceTransformationService.isTransformed(player)) return;
        Pose pose = event.getPose();
        EntityDimensions size = Pose.CROUCHING.equals(pose)
                ? EntityDimensions.scalable(0.62F, 1.50F)
                : EntityDimensions.scalable(0.62F, 1.82F);
        event.setNewSize(size, false);
        event.setNewEyeHeight(Pose.CROUCHING.equals(pose) ? 1.28F : 1.56F);
    }

    @SubscribeEvent public static void resizeTransformedPlayerClient(EntityEvent.Size event) {
        if (!(event.getEntity() instanceof Player player) || !player.level().isClientSide || !player.isAddedToWorld()) return;
        if (!ClientAliceState.isTransformed(player.getUUID())) return;
        Pose pose = event.getPose();
        EntityDimensions size = Pose.CROUCHING.equals(pose)
                ? EntityDimensions.scalable(0.62F, 1.50F)
                : EntityDimensions.scalable(0.62F, 1.82F);
        event.setNewSize(size, false);
        event.setNewEyeHeight(Pose.CROUCHING.equals(pose) ? 1.28F : 1.56F);
    }

    @SubscribeEvent public static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientSovereignPlayerActorState.clear();
        ClientSovereignIsolation.clear();
        ClientDivineAegisState.clear();
        NamelessEndCinematic.clearClientState();
        NamelessPlayerErasureOverlay.clear();
    }

    @SubscribeEvent public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        // Keep the original Forge tick route as a fallback if a target environment does
        // not apply the direct vanilla Redirect. The marker prevents double advancement.
        if (!SovereignHardReentryClient.isDirectVanillaTickDriverActive()) {
            SovereignHardReentryClient.tick(minecraft);
            SovereignHardReentryClient.onWorldAvailable(minecraft);
            NamelessPrincessSummonKeybind.tick(minecraft);
        }
        if (minecraft.level == null) {
            AliceShader.reset();
            AlicePlayerRenderProxy.clear();
            ClientAliceState.clearTransformations();
            ClientSovereignPlayerActorState.clear();
            ClientDivineAegisState.clear();
            NamelessPrincessModelParticle.clear();
            NamelessPrincessVfxRenderer.clearCaches();
            // Keep a received player-erasure cue queued across respawn/dimension gaps.
            // The explicit LoggingOut handler clears it when the connection truly ends.
            net.teramods.alicemod.client.vfx.VfxEngine.clear();
        } else {
            java.util.Set<java.util.UUID> visibleProxies = new java.util.HashSet<>(ClientAliceState.transformedPlayersSnapshot());
            AlicePlayerRenderProxy.retainOnly(visibleProxies);
            if ((minecraft.level.getGameTime() & 1L) == 0L) {
                for (java.util.UUID playerId : ClientDivineAegisState.activePlayers()) {
                    var divinePlayer = minecraft.level.getPlayerByUUID(playerId);
                    if (divinePlayer == null) continue;
                    net.minecraft.world.phys.Vec3 divinePos = divinePlayer.position();
                    double yaw = Math.toRadians(divinePlayer.getYRot());
                    net.minecraft.world.phys.Vec3 side = new net.minecraft.world.phys.Vec3(Math.cos(yaw), 0.0D, Math.sin(yaw));
                    net.minecraft.world.phys.Vec3 back = new net.minecraft.world.phys.Vec3(-Math.sin(yaw), 0.0D, Math.cos(yaw));
                    double rotation = minecraft.level.getGameTime() * 0.055D;
                    for (int shard = 0; shard < 6; shard++) {
                        double angle = rotation + shard * (Math.PI * 2.0D / 6.0D);
                        double radius = 0.43D + (shard % 2) * 0.16D;
                        var point = divinePos.add(Math.cos(angle) * radius,
                                0.22D + (shard % 3) * 0.55D + Math.sin(angle * 1.3D) * 0.12D,
                                Math.sin(angle) * radius * 0.62D);
                        minecraft.level.addParticle(net.minecraft.core.particles.ParticleTypes.END_ROD,
                                point.x, point.y, point.z, -Math.sin(angle) * 0.012D, 0.018D,
                                Math.cos(angle) * 0.012D);
                    }
                    if (minecraft.level.random.nextInt(3) == 0) {
                        var point = divinePos.add((minecraft.level.random.nextDouble() - 0.5D) * 0.7D,
                                0.35D + minecraft.level.random.nextDouble() * 1.35D,
                                (minecraft.level.random.nextDouble() - 0.5D) * 0.7D);
                        minecraft.level.addParticle(net.minecraft.core.particles.ParticleTypes.ENCHANT,
                                point.x, point.y, point.z, 0.0D, 0.035D, 0.0D);
                    }
                }
            }
            AliceShader.apply();
        }
    }
    private static Component shaderLabel() {
        return Component.translatable("options.alicemod.shader", AliceConfig.SHADERS_ENABLED.get() ? "ON" : "OFF");
    }
}
