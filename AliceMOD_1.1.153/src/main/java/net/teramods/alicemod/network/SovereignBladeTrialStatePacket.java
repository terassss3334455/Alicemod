package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.SovereignBladeTrialClient;

import java.util.UUID;
import java.util.function.Supplier;

/** Server-authored target state for the prototype's local boss bar and erasure visuals. */
public final class SovereignBladeTrialStatePacket {
    private final boolean active;
    private final int entityId;
    private final UUID targetId;
    private final UUID ownerId;
    private final String displayName;
    private final double hp;
    private final double maxHp;
    private final int status;
    private final int remainingTicks;
    private final boolean showBossBar;

    public SovereignBladeTrialStatePacket(boolean active, int entityId, UUID targetId, UUID ownerId,
                                          String displayName, double hp, double maxHp,
                                          int status, int remainingTicks, boolean showBossBar) {
        this.active = active;
        this.entityId = entityId;
        this.targetId = targetId == null ? new UUID(0L, 0L) : targetId;
        this.ownerId = ownerId == null ? new UUID(0L, 0L) : ownerId;
        String safeName = displayName == null ? "" : displayName;
        this.displayName = safeName.length() > 256 ? safeName.substring(0, 256) : safeName;
        this.hp = finite(hp);
        this.maxHp = Math.max(1.0D, finite(maxHp));
        this.status = Math.max(0, Math.min(5, status));
        this.remainingTicks = Math.max(0, Math.min(200, remainingTicks));
        this.showBossBar = showBossBar;
    }

    public static SovereignBladeTrialStatePacket clear(UUID ownerId) {
        return new SovereignBladeTrialStatePacket(false, -1, null, ownerId,
                "", 0.0D, 100.0D, 0, 0, false);
    }

    public void encode(FriendlyByteBuf buffer) {
        buffer.writeBoolean(active);
        buffer.writeUUID(ownerId);
        if (!active) return;
        buffer.writeVarInt(entityId);
        buffer.writeUUID(targetId);
        buffer.writeUtf(displayName, 256);
        buffer.writeDouble(hp);
        buffer.writeDouble(maxHp);
        buffer.writeVarInt(status);
        buffer.writeVarInt(remainingTicks);
        buffer.writeBoolean(showBossBar);
    }

    public static SovereignBladeTrialStatePacket decode(FriendlyByteBuf buffer) {
        boolean active = buffer.readBoolean();
        UUID ownerId = buffer.readUUID();
        if (!active) return clear(ownerId);
        return new SovereignBladeTrialStatePacket(true, buffer.readVarInt(), buffer.readUUID(), ownerId,
                buffer.readUtf(256), buffer.readDouble(), buffer.readDouble(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readBoolean());
    }

    public void handle(Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> SovereignBladeTrialClient.accept(this)));
        context.setPacketHandled(true);
    }

    public boolean active() { return active; }
    public int entityId() { return entityId; }
    public UUID targetId() { return targetId; }
    public UUID ownerId() { return ownerId; }
    public String displayName() { return displayName; }
    public double hp() { return hp; }
    public double maxHp() { return maxHp; }
    public int status() { return status; }
    public int remainingTicks() { return remainingTicks; }
    public boolean showBossBar() { return showBossBar; }

    private static double finite(double value) {
        return Double.isFinite(value) ? Math.max(0.0D, value) : 0.0D;
    }
}
