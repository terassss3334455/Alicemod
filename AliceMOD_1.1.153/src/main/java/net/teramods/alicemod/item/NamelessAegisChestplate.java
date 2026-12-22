package net.teramods.alicemod.item;

import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.EquipmentSlot;
import net.teramods.alicemod.AliceMOD;

import java.util.List;

/**
 * Rebuilt end-game cuirass. The registry id is retained so old worlds upgrade
 * their existing chestplate item instead of losing it, but its recipe, displayed
 * identity, and combat role are replaced by the sovereign-forge progression.
 */
public final class NamelessAegisChestplate extends ArmorItem {
    public static final ArmorMaterial MATERIAL = new ArmorMaterial() {
        @Override public int getDurabilityForType(ArmorItem.Type type) {
            return type == ArmorItem.Type.CHESTPLATE ? 1_048_576 : 256;
        }
        @Override public int getDefenseForType(ArmorItem.Type type) {
            return type == ArmorItem.Type.CHESTPLATE ? 80 : 0;
        }
        @Override public int getEnchantmentValue() { return 80; }
        @Override public SoundEvent getEquipSound() { return SoundEvents.ARMOR_EQUIP_NETHERITE; }
        @Override public Ingredient getRepairIngredient() { return Ingredient.of(AliceMOD.SOVEREIGN_CORE.get()); }
        @Override public String getName() { return "alicemod:nameless_aegis_sovereign"; }
        @Override public float getToughness() { return 64.0F; }
        @Override public float getKnockbackResistance() { return 1.0F; }
    };

    public NamelessAegisChestplate(Item.Properties properties) {
        super(MATERIAL, ArmorItem.Type.CHESTPLATE, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, level, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.alicemod.nameless_aegis_chestplate.1"));
        tooltip.add(Component.translatable("tooltip.alicemod.nameless_aegis_chestplate.2"));
        tooltip.add(Component.translatable("tooltip.alicemod.nameless_aegis_chestplate.3"));
    }

    public static boolean protects(LivingEntity entity) {
        if (entity == null) return false;
        ItemStack stack = entity.getItemBySlot(EquipmentSlot.CHEST);
        return !stack.isEmpty() && stack.getItem() instanceof NamelessAegisChestplate;
    }
}
