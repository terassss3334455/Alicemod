package net.teramods.alicemod.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;

import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.Map;

public final class AliceData {
    private static final String ROOT = "AliceMOD";
    private AliceData() {}
    private static CompoundTag root(Player player) {
        CompoundTag persistent = player.getPersistentData();
        if (!persistent.contains(ROOT, CompoundTag.TAG_COMPOUND)) persistent.put(ROOT, new CompoundTag());
        return persistent.getCompound(ROOT);
    }
    public static boolean hasReceivedTablet(Player p) { return root(p).getBoolean("tabletReceived"); }
    public static void setReceivedTablet(Player p) { root(p).putBoolean("tabletReceived", true); }
    public static int getDiamonds(Player p) { return root(p).getInt("diamonds"); }
    public static void addDiamonds(Player p, int amount) { if (amount > 0) root(p).putInt("diamonds", (int) Math.min(2_000_000_000L, (long) getDiamonds(p) + amount)); }
    public static boolean spendDiamonds(Player p, int amount) { if (amount < 0 || getDiamonds(p) < amount) return false; root(p).putInt("diamonds", getDiamonds(p) - amount); return true; }
    public static boolean ownsAlice(Player p) { return root(p).getBoolean("ownsAlice"); }
    public static void setOwnsAlice(Player p, boolean value) { root(p).putBoolean("ownsAlice", value); }
    public static int getLevel(Player p) { return Math.max(1, Math.min(AliceConfig.MAX_LEVEL.get(), root(p).getInt("aliceLevel") == 0 ? 1 : root(p).getInt("aliceLevel"))); }
    public static void setLevel(Player p, int value) { root(p).putInt("aliceLevel", Math.max(1, Math.min(AliceConfig.MAX_LEVEL.get(), value))); }
    public static int getLevelXp(Player p) { return root(p).getInt("levelXp"); }
    public static void addLevelXp(Player p, int value) { root(p).putInt("levelXp", Math.max(0, getLevelXp(p) + Math.max(0, value))); }
    public static int getBond(Player p) { return root(p).getInt("bond"); }
    public static int getBondLevel(Player p) { return Math.max(1, Math.min(100, root(p).getInt("bondLevel") == 0 ? 1 : root(p).getInt("bondLevel"))); }
    public static void addBondXp(Player p, int amount) {
        CompoundTag t = root(p); t.putInt("bond", getBond(p) + Math.max(0, amount));
        int level = getBondLevel(p);
        while (level < 100 && getBond(p) >= level * 100) level++;
        t.putInt("bondLevel", level);
    }
    public static int getStarLevel(Player p) { return Math.max(1, root(p).getInt("starLevel") == 0 ? 1 : root(p).getInt("starLevel")); }
    public static boolean upgradeStar(Player p) {
        int star = getStarLevel(p);
        if (star >= 5 || !consumeItem(p, AliceMOD.ALICE_ELEPH.get(), star * 30)) return false;
        root(p).putInt("starLevel", star + 1);
        return true;
    }
    public static int getSkillMax(String skill) { return "ex".equals(skill) ? 5 : 10; }
    public static int getSkill(Player p, String skill) {
        if (!isValidSkill(skill)) return 1;
        return Math.max(1, Math.min(getSkillMax(skill), root(p).getInt("skill_" + skill) == 0 ? 1 : root(p).getInt("skill_" + skill)));
    }
    private static boolean isValidSkill(String skill) {
        return "ex".equals(skill) || "ns".equals(skill) || "ps".equals(skill) || "ss".equals(skill);
    }
    public static boolean upgradeSkill(Player p, String skill) {
        if (!isValidSkill(skill)) return false;
        int level = getSkill(p, skill);
        int next = level + 1;
        if (level >= getSkillMax(skill)) return false;
        // Tiered Blue Archive-style materials: notes at every tier, BD from tier 4,
        // and artifacts from tier 7. Requirements are checked atomically before consumption.
        Map<net.minecraft.world.item.Item, Integer> costs = new LinkedHashMap<>();
        costs.put(AliceMOD.TECH_NOTE.get(), 2 + level);
        costs.put(AliceMOD.SKILL_DISC.get(), 1 + Math.max(0, (level - 1) / 3));
        if (next >= 4) costs.put(AliceMOD.TACTICAL_BD.get(), 1 + (next >= 8 ? 1 : 0));
        if (next >= 7) costs.put(AliceMOD.ANCIENT_ARTIFACT.get(), 1);
        if (!consumeItems(p, costs)) return false;
        root(p).putInt("skill_" + skill, next);
        return true;
    }
    public static boolean consumeItems(Player p, Map<net.minecraft.world.item.Item, Integer> costs) {
        if (p.getAbilities().instabuild) return true;
        for (Map.Entry<net.minecraft.world.item.Item, Integer> cost : costs.entrySet()) {
            if (cost.getValue() <= 0) continue;
            int found = 0;
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                ItemStack stack = p.getInventory().getItem(i);
                if (stack.is(cost.getKey())) found += stack.getCount();
            }
            if (found < cost.getValue()) return false;
        }
        for (Map.Entry<net.minecraft.world.item.Item, Integer> cost : costs.entrySet()) {
            int left = Math.max(0, cost.getValue());
            for (int i = 0; i < p.getInventory().getContainerSize() && left > 0; i++) {
                ItemStack stack = p.getInventory().getItem(i);
                if (stack.is(cost.getKey())) {
                    int take = Math.min(left, stack.getCount());
                    stack.shrink(take);
                    left -= take;
                }
            }
        }
        return true;
    }
    public static boolean consumeItem(Player p, net.minecraft.world.item.Item item, int count) {
        if (p.getAbilities().instabuild) return true;
        int found = 0;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s.is(item)) found += s.getCount();
        }
        if (found < count) return false;
        int left = count;
        for (int i = 0; i < p.getInventory().getContainerSize() && left > 0; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s.is(item)) { int n = Math.min(left, s.getCount()); s.shrink(n); left -= n; }
        }
        return true;
    }
    public static void give(Player p, ItemStack stack) {
        if (stack.isEmpty()) return;
        ItemStack remaining = stack.copy();
        if (!p.getInventory().add(remaining) && !remaining.isEmpty()) p.drop(remaining, false);
    }
    public static UUID getAliceUuid(Player p) {
        CompoundTag t = root(p);
        if (!t.hasUUID("aliceUuid")) return null;
        return t.getUUID("aliceUuid");
    }
    public static void setAliceUuid(Player p, UUID id) { CompoundTag t = root(p); if (id == null) t.remove("aliceUuid"); else t.putUUID("aliceUuid", id); }
    public static long getGraveCooldownUntil(Player p) { return root(p).getLong("graveCooldownUntil"); }
    public static void setGraveCooldownUntil(Player p, long millis) { root(p).putLong("graveCooldownUntil", millis); }
    public static long getExCooldownUntil(Player p) { return root(p).getLong("exCooldownUntil"); }
    public static void setExCooldownUntil(Player p, long ms) { root(p).putLong("exCooldownUntil", ms); }
    public static void setShopDay(Player p, long day) { root(p).putLong("shopDay", day); }
    public static long getShopDay(Player p) { return root(p).getLong("shopDay"); }
    public static CompoundTag getShop(Player p) { return root(p).getCompound("shop"); }
    public static void setShop(Player p, CompoundTag shop) { root(p).put("shop", shop.copy()); }
    public static void setActiveGrave(Player p, UUID grave) { if (grave == null) root(p).remove("graveUuid"); else root(p).putUUID("graveUuid", grave); }
    public static UUID getActiveGrave(Player p) { return root(p).hasUUID("graveUuid") ? root(p).getUUID("graveUuid") : null; }
}
