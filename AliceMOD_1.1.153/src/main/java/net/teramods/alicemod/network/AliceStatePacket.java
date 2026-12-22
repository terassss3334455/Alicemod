package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public record AliceStatePacket(int diamonds, int level, int maxLevel, int bond, boolean ownsAlice,
                               int ex, int ns, int ps, int ss, int stars,
                               double health, double attack, double defense, double crit, double critDamage,
                               double range, double dodge, double gachaRate,
                               List<ItemStack> shopItems, int[] shopPrices, int[] shopStocks) {
    private static final int MAX_SHOP_ITEMS = 10;

    public static void encode(AliceStatePacket p, FriendlyByteBuf b) {
        b.writeInt(p.diamonds);
        b.writeInt(p.level);
        b.writeInt(p.maxLevel);
        b.writeInt(p.bond);
        b.writeBoolean(p.ownsAlice);
        b.writeInt(p.ex);
        b.writeInt(p.ns);
        b.writeInt(p.ps);
        b.writeInt(p.ss);
        b.writeInt(p.stars);
        b.writeDouble(p.health);
        b.writeDouble(p.attack);
        b.writeDouble(p.defense);
        b.writeDouble(p.crit);
        b.writeDouble(p.critDamage);
        b.writeDouble(p.range);
        b.writeDouble(p.dodge);
        b.writeDouble(p.gachaRate);
        int count = Math.min(MAX_SHOP_ITEMS, p.shopItems == null ? 0 : p.shopItems.size());
        b.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            b.writeItem(p.shopItems.get(i));
            b.writeVarInt(i < p.shopPrices.length ? Math.max(0, p.shopPrices[i]) : 0);
            b.writeVarInt(i < p.shopStocks.length ? Math.max(0, p.shopStocks[i]) : 0);
        }
    }

    public static AliceStatePacket decode(FriendlyByteBuf b) {
        int diamonds = b.readInt();
        int level = b.readInt();
        int maxLevel = b.readInt();
        int bond = b.readInt();
        boolean owns = b.readBoolean();
        int ex = b.readInt();
        int ns = b.readInt();
        int ps = b.readInt();
        int ss = b.readInt();
        int stars = b.readInt();
        double hp = b.readDouble();
        double atk = b.readDouble();
        double def = b.readDouble();
        double crit = b.readDouble();
        double critDamage = b.readDouble();
        double range = b.readDouble();
        double dodge = b.readDouble();
        double gachaRate = b.readDouble();
        int count = Math.max(0, Math.min(MAX_SHOP_ITEMS, b.readVarInt()));
        List<ItemStack> items = new ArrayList<>(count);
        int[] prices = new int[count];
        int[] stocks = new int[count];
        for (int i = 0; i < count; i++) {
            items.add(b.readItem());
            prices[i] = Math.max(0, b.readVarInt());
            stocks[i] = Math.max(0, b.readVarInt());
        }
        return new AliceStatePacket(diamonds, level, maxLevel, bond, owns, ex, ns, ps, ss, stars,
                hp, atk, def, crit, critDamage, range, dodge, gachaRate, items, prices, stocks);
    }

    public static void handle(AliceStatePacket p, Supplier<NetworkEvent.Context> c) {
        NetworkEvent.Context context = c.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
            ItemStack[] items = p.shopItems.stream().map(ItemStack::copy).toArray(ItemStack[]::new);
            net.teramods.alicemod.client.ClientAliceState.update(p.diamonds, p.level, p.maxLevel, p.bond, p.ownsAlice,
                    p.ex, p.ns, p.ps, p.ss, p.stars, p.health, p.attack, p.defense, p.crit,
                    p.critDamage, p.range, p.dodge, p.gachaRate, items, p.shopPrices, p.shopStocks);
        }));
        context.setPacketHandled(true);
    }
}
