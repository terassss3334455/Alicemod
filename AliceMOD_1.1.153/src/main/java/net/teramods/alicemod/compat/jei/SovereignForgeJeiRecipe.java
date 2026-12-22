package net.teramods.alicemod.compat.jei;

import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;

import java.lang.reflect.Method;
import java.util.List;

/**
 * JEI-only view of the project's registered sovereign-forge recipe.
 *
 * This adapter deliberately wraps the recipe type supplied by the running project
 * instead of importing an implementation class that is not part of the public API.
 */
public final class SovereignForgeJeiRecipe {
    private final Recipe<?> recipe;

    public SovereignForgeJeiRecipe(Recipe<?> recipe) {
        if (recipe == null) throw new IllegalArgumentException("recipe must not be null");
        this.recipe = recipe;
    }

    public List<Ingredient> getIngredients() {
        return recipe.getIngredients();
    }

    public int getRecipeWidth() {
        return boundedDimension(readInt("getRecipeWidth", -1), 5);
    }

    public int getRecipeHeight() {
        return boundedDimension(readInt("getRecipeHeight", -1), 5);
    }

    public int getRequiredCount(int ingredientIndex) {
        return Math.max(0, readInt("getRequiredCount", 1, ingredientIndex));
    }

    public ItemStack getResultStack() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return ItemStack.EMPTY;
        ItemStack result = recipe.getResultItem(minecraft.level.registryAccess());
        return result == null ? ItemStack.EMPTY : result.copy();
    }

    private int readInt(String methodName, int fallback, Object... arguments) {
        try {
            Class<?>[] parameterTypes = new Class<?>[arguments.length];
            for (int i = 0; i < arguments.length; i++) {
                parameterTypes[i] = arguments[i] instanceof Integer ? int.class : arguments[i].getClass();
            }
            Method method = recipe.getClass().getMethod(methodName, parameterTypes);
            Object value = method.invoke(recipe, arguments);
            return value instanceof Number number ? number.intValue() : fallback;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return fallback;
        }
    }

    private static int boundedDimension(int value, int fallback) {
        return value < 1 ? fallback : Math.min(5, value);
    }
}
