package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.SovereignBladeTrialStatePacket;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialSavedData;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Client-only digital collapse visuals and a blade-owned boss-bar overlay. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, value = net.minecraftforge.api.distmarker.Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignBladeTrialClient {
    private static final Map<Integer, VisualState> VISUALS = new ConcurrentHashMap<>();
    private static BossBarState bossBar;
    private static ResourceKey<Level> lastDimension;

    private SovereignBladeTrialClient() {}

    public static void accept(SovereignBladeTrialStatePacket packet) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return;
        ensureDimension(minecraft);

        if (packet.ownerId().equals(minecraft.player.getUUID()) && packet.showBossBar()) {
            if (!packet.active()) {
                bossBar = null;
            } else {
                long now = minecraft.level == null ? 0L : minecraft.level.getGameTime();
                bossBar = new BossBarState(packet.displayName(), packet.hp(), packet.maxHp(),
                        packet.status(), now + Math.max(20, packet.remainingTicks() + 40));
            }
        }

        if (!packet.active()) {
            if (bossBar != null && packet.ownerId().equals(minecraft.player.getUUID())) bossBar = null;
            return;
        }
        if (minecraft.level == null) return;
        long now = minecraft.level.getGameTime();
        long expiresAt = packet.status() == SovereignBladeTrialSavedData.REMOVAL_UNCONFIRMED
                || packet.status() == SovereignBladeTrialSavedData.ERASED
                ? Long.MAX_VALUE : now + Math.max(1, packet.remainingTicks());
        VISUALS.put(packet.entityId(), new VisualState(packet.targetId(), packet.status(),
                expiresAt, packet.displayName()));
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            VISUALS.clear();
            bossBar = null;
            lastDimension = null;
            return;
        }
        ensureDimension(minecraft);
        long now = minecraft.level.getGameTime();
        VISUALS.entrySet().removeIf(entry -> entry.getValue().expiresAt() < now);
        if (bossBar != null && bossBar.expiresAt() < now) bossBar = null;

        for (Map.Entry<Integer, VisualState> entry : VISUALS.entrySet()) {
            VisualState state = entry.getValue();
            if (state.status() != SovereignBladeTrialSavedData.ERASING
                    && state.status() != SovereignBladeTrialSavedData.PLAYER_LOGICAL_DEATH) continue;
            Entity entity = minecraft.level.getEntity(entry.getKey());
            if (entity == null || !state.targetId().equals(entity.getUUID())) continue;
            double width = Math.max(0.25D, entity.getBbWidth() * 0.5D);
            double height = Math.max(0.25D, entity.getBbHeight() * 0.5D);
            double x = entity.getX() + (minecraft.level.random.nextDouble() - 0.5D) * width * 2.0D;
            double y = entity.getY() + minecraft.level.random.nextDouble() * Math.max(0.4D, entity.getBbHeight());
            double z = entity.getZ() + (minecraft.level.random.nextDouble() - 0.5D) * width * 2.0D;
            minecraft.level.addParticle(ParticleTypes.REVERSE_PORTAL, x, y, z,
                    (minecraft.level.random.nextDouble() - 0.5D) * 0.035D,
                    0.035D + minecraft.level.random.nextDouble() * 0.08D,
                    (minecraft.level.random.nextDouble() - 0.5D) * 0.035D);
            if (minecraft.level.random.nextInt(3) == 0) {
                minecraft.level.addParticle(ParticleTypes.END_ROD, x, y, z,
                        (minecraft.level.random.nextDouble() - 0.5D) * 0.08D,
                        0.05D, (minecraft.level.random.nextDouble() - 0.5D) * 0.08D);
            }
        }
    }

    private static void ensureDimension(Minecraft minecraft) {
        if (minecraft.level == null) return;
        ResourceKey<Level> current = minecraft.level.dimension();
        if (lastDimension != null && !lastDimension.equals(current)) {
            VISUALS.clear();
            bossBar = null;
        }
        lastDimension = current;
    }

    @SubscribeEvent
    public static void onLivingRender(RenderLivingEvent.Pre<?, ?> event) {
        if (shouldHide(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onPlayerRender(RenderPlayerEvent.Pre event) {
        if (shouldHide(event.getEntity())) event.setCanceled(true);
    }

    public static boolean shouldHideEntity(Entity entity) {
        if (entity == null) return false;
        VisualState state = VISUALS.get(entity.getId());
        if (state == null || !state.targetId().equals(entity.getUUID())) return false;
        if (state.status() != SovereignBladeTrialSavedData.ERASING
                && state.status() != SovereignBladeTrialSavedData.PLAYER_LOGICAL_DEATH
                && state.status() != SovereignBladeTrialSavedData.REMOVAL_PENDING
                && state.status() != SovereignBladeTrialSavedData.REMOVAL_UNCONFIRMED
                && state.status() != SovereignBladeTrialSavedData.ERASED) return false;
        Minecraft minecraft = Minecraft.getInstance();
        return state.expiresAt() == Long.MAX_VALUE
                || (minecraft.level != null && state.expiresAt() >= minecraft.level.getGameTime());
    }

    private static boolean shouldHide(Entity entity) {
        return shouldHideEntity(entity);
    }

    @SubscribeEvent
    public static void onHud(RenderGuiOverlayEvent.Post event) {
        if (!event.getOverlay().id().equals(VanillaGuiOverlay.HOTBAR.id())) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || bossBar == null) return;
        long now = minecraft.level == null ? 0L : minecraft.level.getGameTime();
        if (bossBar.expiresAt() < now) {
            bossBar = null;
            return;
        }

        GuiGraphics graphics = event.getGuiGraphics();
        int center = event.getWindow().getGuiScaledWidth() / 2;
        int width = 240;
        int left = center - width / 2;
        int top = 8;
        int barY = top + 16;
        int barHeight = 8;
        double progress = Math.max(0.0D, Math.min(1.0D, bossBar.hp() / bossBar.maxHp()));

        graphics.fill(left - 5, top - 3, left + width + 5, barY + barHeight + 4, 0xB0100B18);
        graphics.drawCenteredString(minecraft.font, bossBar.name(), center, top, 0xFFE8F7FF);
        graphics.fill(left, barY, left + width, barY + barHeight, 0xFF342B45);
        int filled = (int) Math.round(width * progress);
        if (filled > 0) graphics.fill(left, barY, left + filled, barY + barHeight, 0xFFB56CFF);
        graphics.drawCenteredString(minecraft.font, statusLabel(bossBar.status())
                        + "  " + format(bossBar.hp()) + " / " + format(bossBar.maxHp()),
                center, barY + 10, 0xFFE6D7FF);
    }

    private static String statusLabel(int status) {
        return switch (status) {
            case SovereignBladeTrialSavedData.ERASING -> "完全消滅中";
            case SovereignBladeTrialSavedData.ERASED -> "完全消滅";
            case SovereignBladeTrialSavedData.PLAYER_LOGICAL_DEATH -> "剣の独自死亡状態";
            case SovereignBladeTrialSavedData.REMOVAL_PENDING -> "完全消滅の確認中";
            case SovereignBladeTrialSavedData.REMOVAL_UNCONFIRMED -> "独自HP消失 / 実体削除未確認";
            default -> "独立HP";
        };
    }

    private static String format(double value) {
        return String.format(java.util.Locale.ROOT, "%.0f", value);
    }

    private record VisualState(UUID targetId, int status, long expiresAt, String name) {}
    private record BossBarState(String name, double hp, double maxHp, int status, long expiresAt) {}
}
