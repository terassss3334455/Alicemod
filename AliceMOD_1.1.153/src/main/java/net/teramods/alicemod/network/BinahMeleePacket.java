package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.entity.BinahEntity;
import net.teramods.alicemod.entity.BinahPart;

import java.util.Optional;
import java.util.function.Supplier;

/** Client request for a melee swing against a visible Binah model part. The server re-rays the hit. */
public record BinahMeleePacket(int binahEntityId, int partIndex) {
    public static void encode(BinahMeleePacket packet, FriendlyByteBuf buffer) {
        buffer.writeVarInt(packet.binahEntityId());
        buffer.writeVarInt(packet.partIndex());
    }

    public static BinahMeleePacket decode(FriendlyByteBuf buffer) {
        return new BinahMeleePacket(buffer.readVarInt(), buffer.readVarInt());
    }

    public static void handle(BinahMeleePacket packet, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null || !player.isAlive() || player.isSpectator()) return;
            Entity entity = player.serverLevel().getEntity(packet.binahEntityId());
            if (!(entity instanceof BinahEntity binah) || !binah.isAlive()) return;
            if (packet.partIndex() < 0 || packet.partIndex() >= binah.getParts().length) return;
            if (!(binah.getParts()[packet.partIndex()] instanceof BinahPart part) || !part.isPickable()) return;

            // Validate the current server-side part geometry, view direction, reach and walls.
            Vec3 start = player.getEyePosition();
            double reach = Math.max(0.0D, player.getEntityReach());
            if (reach <= 0.0D) return;
            Vec3 end = start.add(player.getLookAngle().scale(reach));
            Optional<Vec3> intersection = part.getBoundingBox().inflate(0.10D).clip(start, end);
            if (intersection.isEmpty()) return;
            Vec3 hit = intersection.get();
            double hitDistanceSqr = start.distanceToSqr(hit);
            if (hitDistanceSqr > reach * reach + 0.20D) return;

            BlockHitResult blockHit = player.serverLevel().clip(new ClipContext(start, hit,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (blockHit.getType() != BlockHitResult.Type.MISS
                    && start.distanceToSqr(blockHit.getLocation()) + 0.04D < hitDistanceSqr) return;

            // Do not allow a forged packet to hit through another living entity in front.
            AABB rayArea = new AABB(start, hit).inflate(0.16D);
            for (Entity blocker : player.serverLevel().getEntities(player, rayArea,
                    candidate -> candidate.isAlive() && candidate != binah
                            && !(candidate instanceof BinahPart))) {
                Optional<Vec3> blockerHit = blocker.getBoundingBox().clip(start, hit);
                if (blockerHit.isPresent()
                        && start.distanceToSqr(blockerHit.get()) + 0.04D < hitDistanceSqr) return;
            }

            // Reuse vanilla Player.attack so cooldown, weapon damage, criticals, enchantments,
            // durability and Forge attack events are preserved. BinahPart.hurt then routes the
            // accepted strike into Binah's plate/weakpoint, phase-lock and groggy pipeline.
            player.attack(part);
        });
        context.setPacketHandled(true);
    }
}
