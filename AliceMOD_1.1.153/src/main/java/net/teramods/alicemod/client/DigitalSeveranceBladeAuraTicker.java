package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.item.DigitalSeveranceBladeItem;
import org.joml.Vector3f;

/** Two digital-erasure filaments orbit the equipped blade, with sparse data sparks and edge glints. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class DigitalSeveranceBladeAuraTicker {
    private static final DustParticleOptions CYAN = new DustParticleOptions(new Vector3f(0.10F, 0.82F, 1.0F), 0.62F);
    private static final DustParticleOptions VIOLET = new DustParticleOptions(new Vector3f(0.64F, 0.24F, 1.0F), 0.54F);
    private static final DustParticleOptions WHITE = new DustParticleOptions(new Vector3f(0.92F, 0.98F, 1.0F), 0.34F);
    private DigitalSeveranceBladeAuraTicker() { }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;
        long tick = level.getGameTime();
        if ((tick & 1L) != 0L) return;
        for (Player player : level.players()) {
            if (player == null || player.isSpectator() || player.distanceToSqr(mc.player) > 40.0D * 40.0D) continue;
            boolean main = player.getMainHandItem().getItem() instanceof DigitalSeveranceBladeItem;
            boolean off = player.getOffhandItem().getItem() instanceof DigitalSeveranceBladeItem;
            if (!main && !off) continue;

            float yaw = (float)Math.toRadians(player.getYRot());
            Vec3 right = new Vec3(Math.cos(yaw), 0.0D, Math.sin(yaw));
            Vec3 forward = player.getLookAngle().normalize();
            Vec3 up = new Vec3(0.0D, 1.0D, 0.0D);
            Vec3 bladeAxis = forward.scale(0.48D).add(up.scale(0.88D)).normalize();
            Vec3 side = right.subtract(bladeAxis.scale(right.dot(bladeAxis))).normalize();
            Vec3 depth = bladeAxis.cross(side).normalize();
            double handSide = off && !main ? -1.0D : 1.0D;
            Vec3 grip = player.position().add(0.0D, player.getBbHeight() * 0.54D, 0.0D)
                    .add(right.scale(handSide * 0.34D)).add(forward.scale(0.18D));
            double phase = tick * 0.205D + player.getId() * 0.618D;

            // Paired helices follow the blade's long axis instead of clustering around the torso.
            for (int strand = 0; strand < 2; strand++) {
                for (int i = 0; i < 7; i++) {
                    double along = 0.10D + i * 0.19D;
                    double angle = phase + i * 0.88D + strand * Math.PI;
                    double radius = 0.055D + 0.025D * Math.sin(phase * 1.4D + i * 0.6D);
                    Vec3 ring = side.scale(Math.cos(angle) * radius).add(depth.scale(Math.sin(angle) * radius));
                    Vec3 point = grip.add(bladeAxis.scale(along)).add(ring);
                    level.addParticle(strand == 0 ? CYAN : VIOLET, point.x, point.y, point.z,
                            -Math.sin(angle) * 0.004D, 0.008D, Math.cos(angle) * 0.004D);
                    if (i == 1 || i == 4) {
                        level.addParticle(ParticleTypes.ELECTRIC_SPARK, point.x, point.y, point.z,
                                -Math.sin(angle) * 0.012D, 0.014D, Math.cos(angle) * 0.012D);
                    }
                }
            }
            if ((tick + player.getId()) % 6L == 0L) {
                Vec3 tip = grip.add(bladeAxis.scale(1.44D));
                level.addParticle(ParticleTypes.END_ROD, tip.x, tip.y, tip.z, 0.0D, 0.014D, 0.0D);
                level.addParticle(WHITE, tip.x, tip.y, tip.z, 0.0D, 0.006D, 0.0D);
            }
            if ((tick + player.getId()) % 12L == 0L) {
                Vec3 core = grip.add(bladeAxis.scale(0.82D));
                level.addParticle(ParticleTypes.REVERSE_PORTAL, core.x, core.y, core.z,
                        depth.x * 0.018D, depth.y * 0.018D, depth.z * 0.018D);
            }
        }
    }
}
