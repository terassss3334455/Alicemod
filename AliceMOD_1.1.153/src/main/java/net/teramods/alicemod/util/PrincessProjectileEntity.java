package net.teramods.alicemod.util;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;
import net.teramods.alicemod.sovereign.NamelessPrincessAuthority;
import net.teramods.alicemod.sovereign.PrincessProjectileGuard;

import java.util.UUID;

/** Lightweight server projectile owned either by a Kin Entity or the entityless Princess Actor UUID. */
public final class PrincessProjectileEntity extends Entity {
    private static final EntityDataAccessor<Integer> DATA_STYLE = SynchedEntityData.defineId(PrincessProjectileEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_OWNER = SynchedEntityData.defineId(PrincessProjectileEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_OWNER_UUID = SynchedEntityData.defineId(PrincessProjectileEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_FACTION_UUID = SynchedEntityData.defineId(PrincessProjectileEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Float> DATA_SCALE = SynchedEntityData.defineId(PrincessProjectileEntity.class, EntityDataSerializers.FLOAT);
    private int age;
    private boolean alicemod$ownRemoval;

    /** True only while this projectile is expiring or consuming itself after a valid impact. */
    public boolean isOwnRemovalAuthorized() { return alicemod$ownRemoval; }
    public int getLifetimeTicks() { return age; }

    public void discardByOwnLifecycle() {
        alicemod$ownRemoval = true;
        try { super.remove(Entity.RemovalReason.DISCARDED); }
        finally { alicemod$ownRemoval = false; }
        PrincessProjectileGuard.forget(this);
    }

    public PrincessProjectileEntity(EntityType<? extends PrincessProjectileEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
        setNoGravity(true);
    }

    @Override protected void defineSynchedData() {
        entityData.define(DATA_STYLE, 0);
        entityData.define(DATA_OWNER, -1);
        entityData.define(DATA_OWNER_UUID, "");
        entityData.define(DATA_FACTION_UUID, "");
        entityData.define(DATA_SCALE, 1.0F);
    }

    /** Entity-owner overload used by the Reconstructed Kin. */
    public void configure(Entity owner, int style, float scale) {
        entityData.set(DATA_OWNER, owner == null ? -1 : owner.getId());
        entityData.set(DATA_OWNER_UUID, owner == null ? "" : owner.getUUID().toString());
        UUID faction = owner instanceof net.teramods.alicemod.entity.ReconstructedKinEntity kin
                ? kin.getPrincessUuid() : null;
        entityData.set(DATA_FACTION_UUID, faction == null ? "" : faction.toString());
        setCombatData(style, scale);
    }

    /** Actor-owner overload: the Princess has no Entity ID and must not acquire one. */
    public void configure(UUID actorOwner, int style, float scale) {
        entityData.set(DATA_OWNER, -1);
        entityData.set(DATA_OWNER_UUID, "");
        entityData.set(DATA_FACTION_UUID, actorOwner == null ? "" : actorOwner.toString());
        setCombatData(style, scale);
    }

    private void setCombatData(int style, float scale) {
        entityData.set(DATA_STYLE, Math.max(0, Math.min(8, style)));
        entityData.set(DATA_SCALE, Math.max(0.3F, Math.min(3.5F, scale)));
    }

    public int getStyle() { return entityData.get(DATA_STYLE); }
    public float getScale() { return entityData.get(DATA_SCALE); }
    public int getOwnerId() { return entityData.get(DATA_OWNER); }
    public UUID getOwnerActorId() { return parseUuid(entityData.get(DATA_FACTION_UUID)); }
    private UUID getOwnerUuid() { return parseUuid(entityData.get(DATA_OWNER_UUID)); }
    private static UUID parseUuid(String value) {
        if (value == null || value.isBlank()) return null;
        try { return UUID.fromString(value); } catch (IllegalArgumentException ignored) { return null; }
    }

    @Override public void tick() {
        super.tick();
        age++;
        if (age > 180) { discardByOwnLifecycle(); return; }
        Vec3 start = position();
        Vec3 velocity = getDeltaMovement();
        Vec3 end = start.add(velocity);
        if (!level().isClientSide && level() instanceof ServerLevel server) {
            Entity owner = getOwner();
            UUID actorOwner = getOwnerActorId();
            if (owner == null && (actorOwner == null || !NamelessPrincessAuthority.isPresent(server, actorOwner))) {
                discardByOwnLifecycle(); return;
            }
            BlockHitResult blockHit = level().clip(new ClipContext(start, end,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
            double blockDistance = blockHit.getType() == HitResult.Type.MISS ? Double.MAX_VALUE
                    : start.distanceToSqr(blockHit.getLocation());
            AABB search = getBoundingBox().expandTowards(velocity).inflate(0.65D);
            for (Entity target : server.getEntitiesOfClass(Entity.class, search,
                    candidate -> candidate != this && candidate != owner && !candidate.isRemoved()
                            && (actorOwner != null ? !PrincessCombat.isFriendlyActor(actorOwner, candidate)
                            : owner != null && !PrincessCombat.isFriendly(owner, candidate)))) {
                Vec3 closest = target.getBoundingBox().clip(start, end).orElse(null);
                if (closest == null || start.distanceToSqr(closest) > blockDistance) continue;
                impactEntity(target, owner, actorOwner);
                setPos(closest.x, closest.y, closest.z);
                discardByOwnLifecycle();
                return;
            }
            if (actorOwner != null) PrincessCombat.eraseNearbyManaged(server, end, 0.85D, actorOwner, 4);
            else if (owner != null) PrincessCombat.eraseNearbyManaged(server, end, 0.85D, owner.getUUID(), 4);
            if (blockHit.getType() != HitResult.Type.MISS) {
                setPos(blockHit.getLocation().x, blockHit.getLocation().y, blockHit.getLocation().z);
                impactBlock(blockHit, owner, actorOwner);
                discardByOwnLifecycle();
                return;
            }
            setPos(end.x, end.y, end.z);
            setDeltaMovement(velocity.scale(0.992D));
        } else {
            setPos(end.x, end.y, end.z);
        }
    }

    private Entity getOwner() {
        int ownerId = getOwnerId();
        Entity byId = ownerId < 0 ? null : level().getEntity(ownerId);
        if (byId != null) return byId;
        UUID uuid = getOwnerUuid();
        if (uuid != null && level() instanceof ServerLevel server) return server.getEntity(uuid);
        return null;
    }

    private void impactEntity(Entity target, Entity owner, UUID actorOwner) {
        // Every Princess-side projectile is a terminal-void attack. Style changes its visuals only.
        boolean erased = actorOwner != null
                ? PrincessCombat.erase(target, actorOwner, true)
                : owner != null && PrincessCombat.erase(target, owner, true);
        if (erased) PrincessKillAttribution.mark(target.getUUID(), getStyle());
        if (level() instanceof ServerLevel server) {
            if (actorOwner != null) PrincessCombat.eraseNearbyManaged(server, target.position(), 1.25D, actorOwner, 8);
            else if (owner != null) PrincessCombat.eraseNearbyManaged(server, target.position(), 1.25D, owner.getUUID(), 8);
        }
    }

    private void impactBlock(BlockHitResult hit, Entity owner, UUID actorOwner) {
        if (!(level() instanceof ServerLevel server)) return;
        if (actorOwner != null) NamelessPrincessAuthority.reconfigureBlockImpact(server, actorOwner, hit.getBlockPos(), 2);
        else if (owner instanceof net.teramods.alicemod.entity.ReconstructedKinEntity kin && kin.getPrincessUuid() != null)
            NamelessPrincessAuthority.reconfigureBlockImpact(server, kin.getPrincessUuid(), hit.getBlockPos(), 1);
        AABB area = new AABB(position(), position()).inflate(2.4D);
        for (Entity target : server.getEntitiesOfClass(Entity.class, area,
                candidate -> candidate != this && candidate != owner && !candidate.isRemoved()
                        && (actorOwner != null ? !PrincessCombat.isFriendlyActor(actorOwner, candidate)
                        : owner != null && !PrincessCombat.isFriendly(owner, candidate)))) {
            boolean erased = actorOwner != null
                    ? PrincessCombat.erase(target, actorOwner, true)
                    : owner != null && PrincessCombat.erase(target, owner, true);
            if (erased) PrincessKillAttribution.mark(target.getUUID(), getStyle());
        }
        if (actorOwner != null) PrincessCombat.eraseNearbyManaged(server, position(), 2.4D, actorOwner, 8);
        else if (owner != null) PrincessCombat.eraseNearbyManaged(server, position(), 2.4D, owner.getUUID(), 8);
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        age = tag.getInt("Age");
        if (tag.hasUUID("OwnerUUID")) entityData.set(DATA_OWNER_UUID, tag.getUUID("OwnerUUID").toString());
        if (tag.hasUUID("FactionUUID")) entityData.set(DATA_FACTION_UUID, tag.getUUID("FactionUUID").toString());
    }
    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("Age", age);
        UUID ownerUuid = getOwnerUuid();
        UUID factionUuid = getOwnerActorId();
        if (ownerUuid != null) tag.putUUID("OwnerUUID", ownerUuid);
        if (factionUuid != null) tag.putUUID("FactionUUID", factionUuid);
    }
    @Override public boolean isPickable() { return false; }
    @Override public boolean hurt(net.minecraft.world.damagesource.DamageSource source, float amount) { return false; }
    @Override public Packet<ClientGamePacketListener> getAddEntityPacket() { return NetworkHooks.getEntitySpawningPacket(this); }
}
