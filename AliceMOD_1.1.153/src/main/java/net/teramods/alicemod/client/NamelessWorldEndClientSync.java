package net.teramods.alicemod.client;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

import java.lang.reflect.Method;

/** Keeps the client-side apocalypse sky and 512-block shockwave projection in sync with the actor tick. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class NamelessWorldEndClientSync {
    private static final String PRINCESS_CLASS = "net.teramods.alicemod.entity.NamelessPrincessEntity";
    private static volatile Method phaseGetter;
    private static volatile boolean phaseLookupDone;

    private NamelessWorldEndClientSync() { }

    @SubscribeEvent
    public static void onPrincessClientTick(LivingEvent.LivingTickEvent event) {
        LivingEntity actor = event.getEntity();
        if (!actor.level().isClientSide || !PRINCESS_CLASS.equals(actor.getClass().getName())) return;

        int phase = readPhase(actor);
        NamelessPrincessVfxRenderer.updateWorldState(
                new Vec3(actor.getX(), actor.getY(), actor.getZ()),
                Math.max(0.0D, actor.tickCount), phase, actor.level().getGameTime());
    }

    private static int readPhase(LivingEntity actor) {
        if (!phaseLookupDone) {
            synchronized (NamelessWorldEndClientSync.class) {
                if (!phaseLookupDone) {
                    try {
                        phaseGetter = actor.getClass().getMethod("getPhase");
                    } catch (ReflectiveOperationException ignored) {
                        phaseGetter = null;
                    }
                    phaseLookupDone = true;
                }
            }
        }
        Method getter = phaseGetter;
        if (getter != null) {
            try {
                Object value = getter.invoke(actor);
                if (value instanceof Number number) return Math.max(1, Math.min(3, number.intValue()));
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // The phase is cosmetic. Keep the maximum apocalypse presentation if a future entity build changes it.
            }
        }
        return 3;
    }
}
