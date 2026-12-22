package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Invokes vanilla's final damage-application stage without re-entering hurt() gates. */
@Mixin(LivingEntity.class)
public interface SovereignLivingEntityActuallyHurtInvoker {
    @Invoker("actuallyHurt")
    void alicemod$invokeActuallyHurt(DamageSource source, float amount);
}
