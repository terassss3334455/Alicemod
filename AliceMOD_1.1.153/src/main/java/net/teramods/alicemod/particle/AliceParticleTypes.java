package net.teramods.alicemod.particle;

import net.minecraft.core.particles.SimpleParticleType;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import net.teramods.alicemod.AliceMOD;

public final class AliceParticleTypes {
    public static final DeferredRegister<net.minecraft.core.particles.ParticleType<?>> PARTICLES = DeferredRegister.create(ForgeRegistries.PARTICLE_TYPES, AliceMOD.MODID);
    public static final RegistryObject<SimpleParticleType> BLUE_ARC = PARTICLES.register("blue_arc", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> VIOLET_ARC = PARTICLES.register("violet_arc", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> ORANGE_AURA = PARTICLES.register("orange_aura", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> BLUE_AURA = PARTICLES.register("blue_aura", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> CHARGE_SPARK = PARTICLES.register("charge_spark", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> PRISMATIC_FLARE = PARTICLES.register("prismatic_flare", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> ENERGY_RING = PARTICLES.register("energy_ring", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> CYAN_SHARD = PARTICLES.register("cyan_shard", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> NAMELESS_PRINCESS_MODEL = PARTICLES.register("nameless_princess_model", () -> new SimpleParticleType(false));
    private AliceParticleTypes() {}
}
