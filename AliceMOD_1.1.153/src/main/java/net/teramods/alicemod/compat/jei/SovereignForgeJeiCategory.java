package net.teramods.alicemod.compat.jei;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.teramods.alicemod.AliceMOD;

import java.util.ArrayList;
import java.util.List;

/** JEI presentation for the count-aware 5x5 Sovereign Forge recipes. */
public final class SovereignForgeJeiCategory implements IRecipeCategory<SovereignForgeJeiRecipe> {
    public static final RecipeType<SovereignForgeJeiRecipe> RECIPE_TYPE =
            RecipeType.create(AliceMOD.MODID, "sovereign_forge", SovereignForgeJeiRecipe.class);

    private static final int WIDTH = 164;
    private static final int HEIGHT = 108;
    private static final int GRID_X = 5;
    private static final int GRID_Y = 8;
    private final IDrawable background;
    private final IDrawable icon;

    public SovereignForgeJeiCategory(IGuiHelper guiHelper) {
        this.background = guiHelper.createBlankDrawable(WIDTH, HEIGHT);
        this.icon = guiHelper.createDrawableIngredient(VanillaTypes.ITEM_STACK,
                new ItemStack(AliceMOD.SOVEREIGN_FORGE_ITEM.get()));
    }

    @Override
    public RecipeType<SovereignForgeJeiRecipe> getRecipeType() {
        return RECIPE_TYPE;
    }

    @Override
    public Component getTitle() {
        return Component.translatable("jei.category.alicemod.sovereign_forge");
    }

    @Override
    public IDrawable getBackground() {
        return background;
    }

    @Override
    public IDrawable getIcon() {
        return icon;
    }

    @Override
    public int getWidth() {
        return WIDTH;
    }

    @Override
    public int getHeight() {
        return HEIGHT;
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, SovereignForgeJeiRecipe recipe, IFocusGroup focuses) {
        List<Ingredient> ingredients = recipe.getIngredients();
        int width = recipe.getRecipeWidth();
        int height = recipe.getRecipeHeight();
        int slotCount = Math.min(ingredients.size(), width * height);

        for (int index = 0; index < slotCount; index++) {
            Ingredient ingredient = ingredients.get(index);
            int requiredCount = recipe.getRequiredCount(index);
            if (requiredCount <= 0 || ingredient == null || ingredient.isEmpty()) continue;

            int column = index % width;
            int row = index / width;
            List<ItemStack> variants = new ArrayList<>();
            for (ItemStack variant : ingredient.getItems()) {
                if (variant.isEmpty()) continue;
                ItemStack displayed = variant.copy();
                displayed.setCount(requiredCount);
                variants.add(displayed);
            }
            if (variants.isEmpty()) continue;

            builder.addSlot(RecipeIngredientRole.INPUT,
                            GRID_X + column * 18, GRID_Y + row * 18)
                    .setStandardSlotBackground()
                    .addItemStacks(variants);
        }

        builder.addSlot(RecipeIngredientRole.OUTPUT, 124, 43)
                .setOutputSlotBackground()
                .addItemStack(recipe.getResultStack());
    }
}
