package net.teramods.alicemod.util;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.Level;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;
import net.teramods.alicemod.data.AliceData;
import net.teramods.alicemod.data.AliceServerData;
import net.teramods.alicemod.entity.AliceEntity;
import net.teramods.alicemod.entity.AliceGraveEntity;
import net.teramods.alicemod.blockentity.AliceGraveBlockEntity;
import net.teramods.alicemod.network.AliceActionPacket;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

public final class AliceService {
    private AliceService() {}

    public static void handle(ServerPlayer player, AliceActionPacket.Action action, int value) {
        try {
        switch (action) {
            case SUMMON -> summon(player);
            case STORE -> store(player);
            case TOGGLE_BATTLE -> withAlice(player, a -> a.setBattleMode(!a.isBattleMode()));
            case EX -> withAlice(player, a -> { if (!a.triggerEx(player)) message(player, "message.alicemod.ex_unavailable"); });
            case RANGED -> withAlice(player, a -> { if (!a.triggerRanged(player)) message(player, "message.alicemod.ranged_unavailable"); });
            case SPIN -> withAlice(player, a -> { if (!a.triggerSpin(player)) message(player, "message.alicemod.action_busy"); });
            case GUARD -> withAlice(player, a -> { if (!a.triggerGuard(player)) message(player, "message.alicemod.action_busy"); });
            case GACHA_ONE -> pull(player, 1);
            case GACHA_TEN -> pull(player, 10);
            case DEPOSIT_DIAMONDS -> depositDiamonds(player);
            case LEVEL_UP -> levelUp(player, Math.max(1, Math.min(20, value)));
            case UPGRADE_EX -> upgradeSkill(player, "ex");
            case UPGRADE_NS -> upgradeSkill(player, "ns");
            case UPGRADE_PS -> upgradeSkill(player, "ps");
            case UPGRADE_SS -> upgradeSkill(player, "ss");
            case UPGRADE_STAR -> {
                if (AliceData.upgradeStar(player)) {
                    refreshAlice(player);
                    message(player, "message.alicemod.star_upgraded", AliceData.getStarLevel(player));
                } else message(player, "message.alicemod.star_upgrade_failed");
            }
            case SHOP_BUY -> { if (value < 0) ensureShop(player); else buyShopItem(player, value); }
            case FETCH_GRAVE -> fetchNearestGrave(player);
            case PET -> withAlice(player, a -> message(player, "message.alicemod.pet_hint"));
            case AVATAR_EX -> {
                if (!AliceTransformationService.triggerEx(player)) message(player, "message.alicemod.ex_unavailable");
            }
            case AVATAR_RANGED -> {
                if (!AliceTransformationService.triggerRanged(player)) message(player, "message.alicemod.ranged_unavailable");
            }
        }
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("Rejected AliceMOD action {} for {} without stopping the server", action,
                    player.getGameProfile().getName(), failure);
            message(player, "message.alicemod.action_failed");
        }
        net.teramods.alicemod.network.NetworkHandler.syncTo(player);
    }

    private static void summon(ServerPlayer player) {
        if (!AliceData.ownsAlice(player)) { message(player, "message.alicemod.not_owned"); return; }
        if (AliceServerData.get(player.getServer()).getGrave(player.getUUID()) != null) { message(player, "message.alicemod.grave_wait_recovery"); return; }
        if (AliceData.getGraveCooldownUntil(player) > System.currentTimeMillis()) { message(player, "message.alicemod.grave_cooldown"); return; }
        AliceEntity existing = findAlice(player);
        if (existing != null) { message(player, "message.alicemod.already_summoned"); return; }
        Vec3Helper pos = new Vec3Helper(player.getX() - player.getLookAngle().x * 1.5, player.getY(), player.getZ() - player.getLookAngle().z * 1.5);
        AliceEntity alice = new AliceEntity(AliceMOD.ALICE.get(), player.level());
        alice.moveTo(pos.x, pos.y, pos.z, player.getYRot(), 0);
        alice.tame(player);
        alice.setPersistenceRequired();
        alice.applyProgression(player);
        if (player.serverLevel().addFreshEntity(alice)) {
            AliceData.setAliceUuid(player, alice.getUUID());
            AliceServerData.get(player.getServer()).registerAlice(player.getUUID(), alice, player.serverLevel());
        } else {
            message(player, "message.alicemod.summon_failed");
            return;
        }
        message(player, "message.alicemod.summoned");
    }

    public static void storeAlice(ServerPlayer player, AliceEntity alice) {
        if (!alice.isOwnedBy(player)) return;
        AliceData.setAliceUuid(player, null);
        AliceServerData.get(player.getServer()).clearAlice(player.getUUID());
        alice.discard();
        message(player, "message.alicemod.stored");
    }

    private static void store(ServerPlayer player) {
        AliceEntity alice = findAlice(player);
        if (alice == null) { message(player, "message.alicemod.not_summoned"); return; }
        storeAlice(player, alice);
    }

    public static void refreshAlice(ServerPlayer player) {
        AliceEntity alice = findAlice(player);
        if (alice != null) alice.applyProgression(player);
        try { AliceTransformationService.refreshAvatar(player); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD transformed-avatar progression refresh failed for {}",
                    player.getGameProfile().getName(), failure);
        }
    }

    private static AliceEntity findAlice(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) return null;
        AliceServerData index = AliceServerData.get(server);
        AliceServerData.AliceRecord record = index.getAlice(player.getUUID());
        UUID uuid = AliceData.getAliceUuid(player);
        // SavedData and player NBT are written independently. Recover the UUID from the
        // world index if a server stopped between the two saves, preventing duplicate summons.
        if (uuid == null && record != null) {
            uuid = record.entityId();
            AliceData.setAliceUuid(player, uuid);
        }
        if (uuid == null) return null;
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(uuid);
            if (entity instanceof AliceEntity alice && alice.isAlive() && alice.isOwnedBy(player)) return alice;
        }
        // Alice may be in an unloaded chunk after a player reconnects. Load only her
        // recorded chunk before checking the saved entity UUID.
        if (record == null || !record.entityId().equals(uuid)) {
            AliceData.setAliceUuid(player, null);
            return null;
        }
        ServerLevel level = server.getLevel(record.dimension());
        if (level == null) return null;
        level.getChunkAt(record.position());
        Entity entity = level.getEntity(uuid);
        if (entity instanceof AliceEntity alice && alice.isAlive() && alice.isOwnedBy(player)) return alice;
        // The entity was removed externally or its chunk no longer contains it. Clear the stale index.
        index.clearAlice(player.getUUID());
        AliceData.setAliceUuid(player, null);
        return null;
    }

    private static void withAlice(ServerPlayer player, java.util.function.Consumer<AliceEntity> action) {
        AliceEntity alice = findAlice(player);
        if (alice == null) { message(player, "message.alicemod.not_summoned"); return; }
        action.accept(alice);
    }

    private static void pull(ServerPlayer player, int amount) {
        int cost = amount * 12;
        if (!AliceData.spendDiamonds(player, cost)) { message(player, "message.alicemod.not_enough_diamonds"); return; }
        int aliceCopies = 0;
        int treasureCopies = 0;
        for (int i = 0; i < amount; i++) {
            if (player.getRandom().nextDouble() < AliceConfig.GACHA_ALICE_CHANCE.get()) {
                if (AliceData.ownsAlice(player)) { AliceData.give(player, new ItemStack(AliceMOD.ALICE_ELEPH.get(), 10)); aliceCopies++; }
                else { AliceData.setOwnsAlice(player, true); AliceData.give(player, new ItemStack(AliceMOD.HIKARI.get())); aliceCopies++; }
            } else {
                ItemStack reward = randomTreasure(player);
                AliceData.give(player, reward);
                treasureCopies++;
            }
        }
        message(player, "message.alicemod.gacha_result", aliceCopies, treasureCopies);
    }

    private static ItemStack randomTreasure(ServerPlayer player) {
        return switch (player.getRandom().nextInt(6)) {
            case 0 -> new ItemStack(AliceMOD.DIAMOND_ARCHIVE.get(), 1 + player.getRandom().nextInt(3));
            case 1 -> new ItemStack(AliceMOD.REPORT.get(), 2 + player.getRandom().nextInt(4));
            case 2 -> new ItemStack(AliceMOD.SKILL_DISC.get(), 1 + player.getRandom().nextInt(2));
            case 3 -> new ItemStack(AliceMOD.ARONA_COIN.get(), 2 + player.getRandom().nextInt(5));
            case 4 -> new ItemStack(AliceMOD.TREASURE_CACHE.get());
            default -> new ItemStack(Items.EMERALD, 2 + player.getRandom().nextInt(5));
        };
    }

    private static void depositDiamonds(ServerPlayer player) {
        int total = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(Items.DIAMOND) || stack.is(AliceMOD.DIAMOND_ARCHIVE.get())) {
                total += stack.getCount(); stack.setCount(0);
            }
        }
        AliceData.addDiamonds(player, total);
        message(player, "message.alicemod.diamonds_deposited", total);
    }

    private static void levelUp(ServerPlayer player, int count) {
        if (!AliceData.ownsAlice(player)) { message(player, "message.alicemod.not_owned"); return; }
        int level = AliceData.getLevel(player);
        int max = AliceConfig.MAX_LEVEL.get();
        int raised = 0;
        while (raised < count && level < max && AliceData.consumeItem(player, AliceMOD.REPORT.get(), Math.max(1, 1 + level / 10))) {
            level++; raised++;
        }
        AliceData.setLevel(player, level);
        AliceEntity alice = findAlice(player);
        if (alice != null) alice.applyProgression(player);
        message(player, "message.alicemod.level_up", raised, level);
    }

    private static void upgradeSkill(ServerPlayer player, String skill) {
        if (!AliceData.ownsAlice(player)) return;
        if (!AliceData.upgradeSkill(player, skill)) { message(player, "message.alicemod.skill_upgrade_failed"); return; }
        AliceEntity alice = findAlice(player);
        if (alice != null) alice.applyProgression(player);
        message(player, "message.alicemod.skill_upgraded", skill, AliceData.getSkill(player, skill));
    }

    /**
     * Shop generation is deliberately isolated from player login. A broken third-party
     * item implementation must never be able to crash the integrated/dedicated server.
     */
    private static void ensureShop(ServerPlayer player) {
        try {
            ensureShopUnsafe(player);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("AliceMOD daily shop generation failed for {}; switching to safe vanilla catalog",
                    player.getGameProfile().getName(), failure);
            try {
                installFallbackShop(player);
            } catch (RuntimeException | LinkageError fallbackFailure) {
                AliceMOD.LOGGER.error("AliceMOD fallback shop could not be installed; using an empty catalog", fallbackFailure);
                try {
                    CompoundTag empty = new CompoundTag();
                    empty.putInt("catalogVersion", 6);
                    empty.put("items", new ListTag());
                    AliceData.setShop(player, empty);
                    AliceData.setShopDay(player, player.getServer().overworld().getDayTime() / 24000L);
                } catch (RuntimeException | LinkageError ignored) {
                    // Login/state synchronization is more important than shop persistence.
                }
            }
        }
    }

    private static void ensureShopUnsafe(ServerPlayer player) {
        long day = player.getServer().overworld().getDayTime() / 24000L;
        CompoundTag previousShop = AliceData.getShop(player);
        if (AliceData.getShopDay(player) == day && previousShop.getInt("catalogVersion") >= 6
                && !previousShop.getList("items", 10).isEmpty()) return;

        // Build offers from the live Forge item registry, not just crafting outputs.
        // This allows weapons, curios, drops and other mod items with no recipe to appear.
        List<ItemStack> vanilla = new ArrayList<>();
        List<ItemStack> modded = new ArrayList<>();
        List<ItemStack> aliceItems = new ArrayList<>();
        int rejectedItems = 0;
        // A third-party Item implementation must not be able to abort the entire login-time catalog.
        for (Item item : net.minecraftforge.registries.ForgeRegistries.ITEMS.getValues()) {
            try {
                if (item == Items.AIR || isExcludedShopItem(item)) continue;
                ResourceLocation id = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(item);
                if (id == null) continue;
                ItemStack stack = new ItemStack(item);
                if (stack.isEmpty() || stack.getMaxStackSize() <= 0) continue;
                if (id.getNamespace().equals("minecraft")) vanilla.add(stack);
                else if (id.getNamespace().equals(AliceMOD.MODID)) aliceItems.add(stack);
                else modded.add(stack);
            } catch (RuntimeException | LinkageError itemFailure) {
                if (rejectedItems++ < 5) AliceMOD.LOGGER.warn("Skipping incompatible shop item class {}", item.getClass().getName(), itemFailure);
            }
        }

        java.util.Random random = new java.util.Random(player.getUUID().getMostSignificantBits()
                ^ player.getUUID().getLeastSignificantBits() ^ day * 0x9E3779B97F4A7C15L);
        Collections.shuffle(vanilla, random);
        Collections.shuffle(modded, random);
        Collections.shuffle(aliceItems, random);
        List<ItemStack> candidates = new ArrayList<>(10);
        // Bias the daily line-up toward add-on content while keeping a few familiar basics.
        takeShopItems(modded, candidates, 6);
        takeShopItems(aliceItems, candidates, 1);
        takeShopItems(vanilla, candidates, 3);
        if (candidates.size() < 10) {
            takeShopItems(modded, candidates, 10 - candidates.size());
            takeShopItems(vanilla, candidates, 10 - candidates.size());
            takeShopItems(aliceItems, candidates, 10 - candidates.size());
        }

        ListTag list = new ListTag();
        int rejectedOffers = 0;
        for (ItemStack offer : candidates) {
            try {
                if (offer == null || offer.isEmpty()) continue;
                ItemStack stack = offer.copy();
                int stackLimit = Math.max(1, stack.getMaxStackSize());
                int stock = stackLimit > 1 ? Math.min(8, stackLimit) : 1;
                stack.setCount(1);
                CompoundTag entry = new CompoundTag();
                entry.put("stack", stack.save(new CompoundTag()));
                entry.putInt("price", calculateStablePrice(stack));
                entry.putInt("stock", stock);
                list.add(entry);
            } catch (RuntimeException | LinkageError offerFailure) {
                if (rejectedOffers++ < 5) AliceMOD.LOGGER.warn("Skipping an incompatible daily shop offer", offerFailure);
            }
        }
        if (list.isEmpty()) {
            installFallbackShop(player);
            return;
        }
        CompoundTag shop = new CompoundTag();
        shop.putInt("catalogVersion", 6);
        shop.put("items", list);
        AliceData.setShop(player, shop); AliceData.setShopDay(player, day);
    }

    private static boolean isExcludedShopItem(Item item) {
        return item == AliceMOD.TABLET.get() || item == AliceMOD.ALICE_SPAWN_EGG.get()
                || item == AliceMOD.GRAVE_BLOCK_ITEM.get() || item == AliceMOD.ALICE_BOSS_SPAWN_EGG.get()
                || item == AliceMOD.ALICE_AVATAR_KEY.get() || item == AliceMOD.DIAMOND_ARCHIVE.get()
                || item == AliceMOD.ALICE_ELEPH.get() || item == AliceMOD.REPORT.get()
                || item == AliceMOD.SKILL_DISC.get() || item == AliceMOD.TECH_NOTE.get()
                || item == AliceMOD.TACTICAL_BD.get() || item == AliceMOD.ANCIENT_ARTIFACT.get()
                || item == AliceMOD.ARONA_COIN.get();
    }

    private static void takeShopItems(List<ItemStack> source, List<ItemStack> output, int count) {
        for (ItemStack candidate : source) {
            if (count <= 0 || output.size() >= 10) break;
            boolean duplicate = output.stream().anyMatch(existing -> ItemStack.isSameItemSameTags(existing, candidate));
            if (!duplicate) { output.add(candidate.copy()); count--; }
        }
    }

    /**
     * Stable shop pricing that does not invoke ItemStack#getRarity or enum switch maps.
     * A few third-party mods replace/transform rarity implementations at runtime; shop
     * synchronization must remain independent of that optional cosmetic metadata.
     */
    private static int calculateStablePrice(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 3;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) return 6;
        String path = id.getPath();
        if (stack.isDamageableItem() || path.contains("netherite") || path.contains("elytra")
                || path.endsWith("_sword") || path.endsWith("_axe") || path.endsWith("_pickaxe")
                || path.endsWith("_armor") || path.endsWith("_helmet") || path.endsWith("_chestplate")
                || path.endsWith("_leggings") || path.endsWith("_boots")) return 24;
        if (!"minecraft".equals(id.getNamespace())) return 12;
        return stack.getMaxStackSize() == 1 ? 12 : 6;
    }

    private static void installFallbackShop(ServerPlayer player) {
        ListTag list = new ListTag();
        ItemStack[] fallback = { new ItemStack(Items.IRON_INGOT), new ItemStack(Items.GOLD_INGOT),
                new ItemStack(Items.EMERALD), new ItemStack(Items.DIAMOND) };
        int[] prices = { 6, 12, 12, 24 };
        int[] stocks = { 8, 8, 4, 2 };
        for (int i = 0; i < fallback.length; i++) {
            CompoundTag entry = new CompoundTag();
            ItemStack stack = fallback[i];
            stack.setCount(1);
            entry.put("stack", stack.save(new CompoundTag()));
            entry.putInt("price", prices[i]);
            entry.putInt("stock", stocks[i]);
            list.add(entry);
        }
        CompoundTag shop = new CompoundTag();
        shop.putInt("catalogVersion", 6);
        shop.put("items", list);
        AliceData.setShop(player, shop);
        AliceData.setShopDay(player, player.getServer().overworld().getDayTime() / 24000L);
    }

    public record ShopOffer(ItemStack stack, int price, int stock) {}

    /** Full item stacks are synchronized so the client can render real item icons, not text-only rows. */
    public static List<ShopOffer> getShopOffers(ServerPlayer player) {
        List<ShopOffer> offers = new ArrayList<>(10);
        try {
            ensureShop(player);
            ListTag list = AliceData.getShop(player).getList("items", 10);
            for (int i = 0; i < list.size() && i < 10; i++) {
                try {
                    CompoundTag entry = list.getCompound(i);
                    ItemStack stack = ItemStack.of(entry.getCompound("stack"));
                    if (stack.isEmpty()) continue;
                    offers.add(new ShopOffer(stack.copy(), Math.max(0, entry.getInt("price")),
                            Math.max(0, Math.min(64, entry.getInt("stock")))));
                } catch (RuntimeException | LinkageError entryFailure) {
                    AliceMOD.LOGGER.warn("Skipping unreadable AliceMOD shop entry {} for {}", i,
                            player.getGameProfile().getName(), entryFailure);
                }
            }
        } catch (RuntimeException | LinkageError readFailure) {
            AliceMOD.LOGGER.error("Could not read AliceMOD shop data for {}; login sync will continue without offers",
                    player.getGameProfile().getName(), readFailure);
        }
        return offers;
    }

    /** Kept for compatibility with older integrations that read simple textual shop data. */
    public static String[] getShopLines(ServerPlayer player) {
        String[] lines = new String[10];
        try {
            List<ShopOffer> offers = getShopOffers(player);
            for (int i = 0; i < 10; i++) {
                if (i >= offers.size()) { lines[i] = (i + 1) + ". ---"; continue; }
                ShopOffer offer = offers.get(i);
                String name;
                try { name = offer.stack().getHoverName().getString(); }
                catch (RuntimeException | LinkageError nameFailure) { name = "Unknown Item"; }
                lines[i] = (i + 1) + ". " + name + " x" + offer.stock() + " / " + offer.price() + "D";
            }
        } catch (RuntimeException | LinkageError failure) {
            for (int i = 0; i < 10; i++) lines[i] = (i + 1) + ". ---";
        }
        return lines;
    }

    private static void buyShopItem(ServerPlayer player, int index) {
        ensureShop(player);
        CompoundTag shop = AliceData.getShop(player);
        ListTag list = shop.getList("items", 10);
        if (index < 0 || index >= list.size()) return;
        CompoundTag entry = list.getCompound(index);
        int stock = entry.getInt("stock");
        if (stock <= 0) return;
        ItemStack wanted = ItemStack.of(entry.getCompound("stack"));
        if (wanted.isEmpty()) return;
        int price = Math.max(1, entry.getInt("price"));
        int quantity = Math.max(1, Math.min(wanted.getMaxStackSize(), stock));
        int totalPrice = price * quantity;
        if (!AliceData.spendDiamonds(player, totalPrice)) { message(player, "message.alicemod.not_enough_diamonds"); return; }
        ItemStack purchased = wanted.copy(); purchased.setCount(quantity);
        AliceData.give(player, purchased);
        entry.putInt("stock", stock - quantity);
        wanted.shrink(quantity); entry.put("stack", wanted.save(new CompoundTag()));
        list.set(index, entry); shop.put("items", list); AliceData.setShop(player, shop);
        message(player, "message.alicemod.purchase_complete");
    }

    public static void recoverGrave(ServerPlayer player, Level level, BlockPos pos, AliceGraveBlockEntity grave) {
        if (level.isClientSide || grave.getOwnerId() == null || !grave.getOwnerId().equals(player.getUUID())) return;
        UUID active = AliceData.getActiveGrave(player);
        if (active != null && grave.getGraveId() != null && !active.equals(grave.getGraveId())) return;
        AliceData.setActiveGrave(player, null);
        AliceData.setAliceUuid(player, null);
        AliceServerData data = AliceServerData.get(player.getServer());
        data.clearGrave(player.getUUID());
        data.clearAlice(player.getUUID());
        AliceData.setGraveCooldownUntil(player, System.currentTimeMillis() + AliceConfig.GRAVE_COOLDOWN_MINUTES.get() * 60_000L);
        level.removeBlock(pos, false);
        message(player, "message.alicemod.grave_recovered");
    }

    public static void recoverGrave(Player player, AliceGraveEntity grave) {
        if (!(player instanceof ServerPlayer sp) || grave.getOwnerId() == null || !grave.getOwnerId().equals(player.getUUID())) return;
        UUID active = AliceData.getActiveGrave(player);
        if (active != null && !active.equals(grave.getUUID())) return;
        AliceData.setActiveGrave(player, null);
        AliceData.setAliceUuid(player, null);
        AliceServerData.get(sp.getServer()).clearGrave(player.getUUID());
        AliceServerData.get(sp.getServer()).clearAlice(player.getUUID());
        AliceData.setGraveCooldownUntil(player, System.currentTimeMillis() + AliceConfig.GRAVE_COOLDOWN_MINUTES.get() * 60_000L);
        grave.discard();
        message(sp, "message.alicemod.grave_recovered");
    }

    private static void fetchNearestGrave(ServerPlayer player) {
        AliceServerData.GraveRecord record = AliceServerData.get(player.getServer()).getGrave(player.getUUID());
        if (record == null) { message(player, "message.alicemod.no_grave"); return; }
        ServerLevel level = player.getServer().getLevel(record.dimension());
        if (level == null) { message(player, "message.alicemod.no_grave"); return; }
        level.getChunkAt(record.position());
        BlockEntity blockEntity = level.getBlockEntity(record.position());
        if (blockEntity instanceof AliceGraveBlockEntity grave && player.getUUID().equals(grave.getOwnerId())
                && (grave.getGraveId() == null || record.entityId().equals(grave.getGraveId()))) {
            recoverGrave(player, level, record.position(), grave);
            return;
        }
        // Backward compatibility for graves created by older addon builds.
        Entity entity = level.getEntity(record.entityId());
        if (entity instanceof AliceGraveEntity legacy) recoverGrave(player, legacy);
        else {
            AliceServerData.get(player.getServer()).clearGrave(player.getUUID());
            AliceData.setActiveGrave(player, null);
            message(player, "message.alicemod.no_grave");
        }
    }

    private static void message(ServerPlayer player, String key, Object... args) { player.sendSystemMessage(Component.translatable(key, args)); }
    private record Vec3Helper(double x, double y, double z) {}
}
