package net.teramods.alicemod.client;

import net.minecraft.world.item.ItemStack;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ClientAliceState {
    public static volatile int diamonds;
    public static volatile int level = 1;
    public static volatile int maxLevel = 90;
    public static volatile int bond = 1;
    public static volatile boolean ownsAlice;
    public static volatile int ex = 1, ns = 1, ps = 1, ss = 1, stars = 1;
    public static volatile double health = 21, attack = 5, defense = 6, crit = 230, critDamage = 2, range = 85, dodge = 170, gachaRate = 0.025;
    public static volatile ItemStack[] shopItems = new ItemStack[0];
    public static volatile int[] shopPrices = new int[0];
    public static volatile int[] shopStocks = new int[0];
    public static volatile int shopRevision;
    private static final Set<UUID> TRANSFORMED_PLAYERS = ConcurrentHashMap.newKeySet();

    public static void setTransformed(UUID playerId, boolean active) {
        if (playerId == null) return;
        if (active) TRANSFORMED_PLAYERS.add(playerId);
        else {
            TRANSFORMED_PLAYERS.remove(playerId);
            AlicePlayerRenderProxy.remove(playerId);
        }
        try {
            var minecraft = net.minecraft.client.Minecraft.getInstance();
            if (minecraft.level != null) {
                var player = minecraft.level.getPlayerByUUID(playerId);
                if (player != null) player.refreshDimensions();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // State sync must not crash the client if a world is unloading.
        }
    }

    public static boolean isTransformed(UUID playerId) {
        return playerId != null && TRANSFORMED_PLAYERS.contains(playerId);
    }

    public static void clearTransformations() {
        TRANSFORMED_PLAYERS.clear();
        AlicePlayerRenderProxy.clear();
    }

    public static Set<UUID> transformedPlayersSnapshot() { return Set.copyOf(TRANSFORMED_PLAYERS); }

    private ClientAliceState() {}

    public static void update(int d, int l, int max, int b, boolean owns,
                              int exLevel, int nsLevel, int psLevel, int ssLevel, int starLevel,
                              double hp, double atk, double def, double critical, double criticalDamage,
                              double rangeBlocks, double dodgeValue, double rate,
                              ItemStack[] items, int[] prices, int[] stocks) {
        diamonds = d;
        level = l;
        maxLevel = max;
        bond = b;
        ownsAlice = owns;
        ex = exLevel;
        ns = nsLevel;
        ps = psLevel;
        ss = ssLevel;
        stars = starLevel;
        health = hp;
        attack = atk;
        defense = def;
        crit = critical;
        critDamage = criticalDamage;
        range = rangeBlocks;
        dodge = dodgeValue;
        gachaRate = rate;
        shopItems = copyStacks(items);
        shopPrices = prices == null ? new int[0] : prices.clone();
        shopStocks = stocks == null ? new int[0] : stocks.clone();
        shopRevision++;
    }

    private static ItemStack[] copyStacks(ItemStack[] input) {
        if (input == null) return new ItemStack[0];
        ItemStack[] result = new ItemStack[input.length];
        for (int i = 0; i < input.length; i++) result[i] = input[i] == null ? ItemStack.EMPTY : input[i].copy();
        return result;
    }
}
