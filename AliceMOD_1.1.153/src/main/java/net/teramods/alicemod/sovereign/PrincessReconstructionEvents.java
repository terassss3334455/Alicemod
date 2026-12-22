package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.ReconstructedKinEntity;
import net.teramods.alicemod.util.PrincessCombat;

import java.util.UUID;

/** Converts only creatures actually killed by the Princess Actor or one of her Kin. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class PrincessReconstructionEvents {
    private PrincessReconstructionEvents() { }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onPrincessKill(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide || !(victim instanceof Mob) || victim instanceof ReconstructedKinEntity
                || victim instanceof Player || !(victim.level() instanceof ServerLevel level)) return;

        UUID actorId = PrincessCombat.consumeReconstructionSource(victim);
        if (actorId == null && event.getSource().getEntity() instanceof ReconstructedKinEntity kin)
            actorId = kin.getPrincessUuid();
        if (actorId == null || !NamelessPrincessAuthority.isPresent(level, actorId)) return;

        NamelessPrincessAuthority.createReconstructedKinForTarget(level, actorId, victim.position(), victim.getYRot());
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.PORTAL,
                victim.getX(), victim.getY() + victim.getBbHeight() * 0.5D, victim.getZ(),
                36, victim.getBbWidth() * 0.38D, victim.getBbHeight() * 0.32D,
                victim.getBbWidth() * 0.38D, 0.06D);
        level.playSound(null, victim.blockPosition(), AliceMOD.PRINCESS_RECONSTRUCT.get(),
                net.minecraft.sounds.SoundSource.HOSTILE, 1.35F, 0.92F);
    }
}
