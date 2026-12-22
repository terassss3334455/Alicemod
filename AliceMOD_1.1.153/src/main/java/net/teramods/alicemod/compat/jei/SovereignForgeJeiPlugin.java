package net.teramods.alicemod.compat.jei;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.teramods.alicemod.AliceMOD;

import java.util.ArrayList;
import java.util.List;

/** Optional client-side JEI integration. JEI is not a mandatory AliceMOD dependency. */
@JeiPlugin
public final class SovereignForgeJeiPlugin implements IModPlugin {
    private static final ResourceLocation UID = new ResourceLocation(AliceMOD.MODID, "jei_plugin");

    @Override
    public ResourceLocation getPluginUid() {
        return UID;
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        registration.addRecipeCategories(new SovereignForgeJeiCategory(
                registration.getJeiHelpers().getGuiHelper()));
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void registerRecipes(IRecipeRegistration registration) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;

        // Use the registered recipe type without binding this integration to an
        // implementation class that may be package-private or version-specific.
        List<?> sourceRecipes = minecraft.level.getRecipeManager().getAllRecipesFor(
                (RecipeType) AliceMOD.SOVEREIGN_FORGE_RECIPE_TYPE);
        List<SovereignForgeJeiRecipe> recipes = new ArrayList<>();
        for (Object candidate : sourceRecipes) {
            // Minecraft 1.20.1 exposes the recipes directly (RecipeHolder is a newer API).
            if (candidate instanceof Recipe<?> recipe) {
                recipes.add(new SovereignForgeJeiRecipe(recipe));
            }
        }
        registration.addRecipes(SovereignForgeJeiCategory.RECIPE_TYPE, recipes);
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        registration.addRecipeCatalyst(new ItemStack(AliceMOD.SOVEREIGN_FORGE_ITEM.get()),
                SovereignForgeJeiCategory.RECIPE_TYPE);
    }
}
