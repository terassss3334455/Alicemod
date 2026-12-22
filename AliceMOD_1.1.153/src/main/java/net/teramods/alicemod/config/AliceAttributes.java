package net.teramods.alicemod.config;

import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import net.teramods.alicemod.AliceMOD;

/** Attributes whose ranges intentionally exceed vanilla's armor/secondary-stat limits. */
public final class AliceAttributes {
    public static final DeferredRegister<Attribute> ATTRIBUTES = DeferredRegister.create(ForgeRegistries.ATTRIBUTES, AliceMOD.MODID);
    public static final RegistryObject<Attribute> DEFENSE = ATTRIBUTES.register("defense", () ->
            new RangedAttribute("attribute.name.alicemod.defense", 6.0, 0.0, 2048.0).setSyncable(true));
    public static final RegistryObject<Attribute> CRIT = ATTRIBUTES.register("crit", () ->
            new RangedAttribute("attribute.name.alicemod.crit", 230.0, 0.0, 100000.0).setSyncable(true));
    public static final RegistryObject<Attribute> DODGE = ATTRIBUTES.register("dodge", () ->
            new RangedAttribute("attribute.name.alicemod.dodge", 170.0, 0.0, 100000.0).setSyncable(true));
    public static final RegistryObject<Attribute> CRIT_DAMAGE = ATTRIBUTES.register("crit_damage", () ->
            new RangedAttribute("attribute.name.alicemod.crit_damage", 2.0, 0.0, 100.0).setSyncable(true));

    private AliceAttributes() {}
}
