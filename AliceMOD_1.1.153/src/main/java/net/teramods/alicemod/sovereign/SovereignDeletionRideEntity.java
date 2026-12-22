package net.teramods.alicemod.sovereign;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;

import java.util.UUID;

/**
 * A transient lightning-like vehicle. The vehicle type is registered with noSave(), so
 * passengers are only serialised through this root vehicle and are not written independently.
 */
public final class SovereignDeletionRideEntity extends Entity {
    private UUID ownerId;
    private UUID targetId;
    private int visualTick;

    public SovereignDeletionRideEntity(EntityType<? extends SovereignDeletionRideEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
        this.setNoGravity(true);
    }

    public void bind(UUID ownerId, UUID targetId) {
        this.ownerId = ownerId;
        this.targetId = targetId;
    }

    public UUID getOwnerId() { return ownerId; }
    public UUID getTargetId() { return targetId; }

    public boolean isLockedPassenger(Entity entity) {
        return entity != null && targetId != null && targetId.equals(entity.getUUID());
    }

    /** Reattach the exact target whenever another system attempts an ordinary dismount. */
    public boolean ensureTargetMounted() {
        if (!(level() instanceof ServerLevel serverLevel) || targetId == null) return false;
        Entity target = serverLevel.getEntity(targetId);
        if (target == null || target.isRemoved() || target == this) return false;
        if (target.getVehicle() != this && !target.startRiding(this, true)) return false;
        if (target.getVehicle() != this || !hasPassenger(target)) return false;
        setPos(target.getX(), target.getY() - getPassengersRidingOffset(), target.getZ());
        setDeltaMovement(Vec3.ZERO);
        return true;
    }


    @Override
    protected void defineSynchedData() { }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) { }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) { }

    @Override
    protected boolean canAddPassenger(Entity passenger) {
        return isLockedPassenger(passenger) && getPassengers().isEmpty();
    }

    @Override
    public double getPassengersRidingOffset() { return 0.52D; }

    @Override
    public void tick() {
        super.tick();
        setNoGravity(true);
        setDeltaMovement(Vec3.ZERO);
        if (level() instanceof ServerLevel serverLevel) {
            boolean mounted = ensureTargetMounted();
            if (!mounted) {
                // A missing or terminal target cannot be resurrected by this transient ride.
                if (targetId == null || serverLevel.getEntity(targetId) == null) discard();
                return;
            }
            if ((tickCount & 1) == 0) emitLightning(serverLevel);
        }
    }

    private void emitLightning(ServerLevel level) {
        Entity target = targetId == null ? null : level.getEntity(targetId);
        if (target == null) return;
        double cx = target.getX();
        double cy = target.getY() + target.getBbHeight() * 0.48D;
        double cz = target.getZ();
        double radius = Math.max(0.42D, Math.min(0.95D, target.getBbWidth() * 0.62D));
        double phase = (tickCount + visualTick++ * 0.35D) * 0.31D;
        for (int strand = 0; strand < 6; strand++) {
            double angle = phase + (Math.PI * 2.0D * strand / 6.0D);
            double x = Math.cos(angle) * radius;
            double z = Math.sin(angle) * radius;
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK,
                    cx + x, cy - 0.55D, cz + z, 2, 0.035D, 0.08D, 0.035D, 0.01D);
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK,
                    cx - x * 0.42D, cy + 0.55D, cz - z * 0.42D, 1,
                    0.04D, 0.12D, 0.04D, 0.015D);
        }
        if ((tickCount % 10) == 0) {
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.FLASH,
                    cx, cy, cz, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        }
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }

    @Override
    public boolean isPickable() { return false; }

    @Override
    public boolean isPushable() { return false; }
}
