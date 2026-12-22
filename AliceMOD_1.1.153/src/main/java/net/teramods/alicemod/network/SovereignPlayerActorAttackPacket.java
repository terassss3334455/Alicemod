package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.sovereign.SovereignPlayerActorService;

import java.util.UUID;
import java.util.function.Supplier;

/** Server-validated melee request for remote players represented only by Actor render proxies. */
public record SovereignPlayerActorAttackPacket(UUID targetId) {
    public static void encode(SovereignPlayerActorAttackPacket packet, FriendlyByteBuf buffer) {
        buffer.writeUUID(packet.targetId);
    }

    public static SovereignPlayerActorAttackPacket decode(FriendlyByteBuf buffer) {
        return new SovereignPlayerActorAttackPacket(buffer.readUUID());
    }

    public static void handle(SovereignPlayerActorAttackPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer attacker = context.getSender();
            if (attacker == null || attacker.isRemoved() || packet.targetId == null
                    || packet.targetId.equals(attacker.getUUID()) || attacker.getServer() == null) return;
            ServerPlayer target = attacker.getServer().getPlayerList().getPlayer(packet.targetId);
            if (target == null || target.isRemoved()
                    || target.level() != attacker.level() || !target.isAlive()) return;

            double reach = Math.max(0.0D, Math.min(6.0D, attacker.getEntityReach()));
            Vec3 start = attacker.getEyePosition();
            Vec3 end = start.add(attacker.getLookAngle().scale(reach));
            var hit = target.getBoundingBox().inflate(0.15D).clip(start, end);
            if (hit.isEmpty() || start.distanceToSqr(hit.get()) > reach * reach) return;

            BlockHitResult wall = attacker.serverLevel().clip(new ClipContext(start, end,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, attacker));
            if (wall.getType() != HitResult.Type.MISS
                    && start.distanceToSqr(wall.getLocation()) + 0.04D < start.distanceToSqr(hit.get())) return;

            // The existing Player combat implementation remains the final resolver;
            // target discovery and replication are Actor-backed and independent of EntityLookup.
            attacker.attack(target);
            SovereignPlayerActorService.recordAction(attacker, "ATTACK_PLAYER_ACTOR", target.getUUID());
        });
        context.setPacketHandled(true);
    }
}
