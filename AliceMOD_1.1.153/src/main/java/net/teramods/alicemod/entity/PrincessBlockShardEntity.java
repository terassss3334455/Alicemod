package net.teramods.alicemod.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;

import java.util.Optional;
import java.util.UUID;

/** Client-rendered block fragments plus a bespoke faceted crystal-anchor mode for the tower crown. */
public final class PrincessBlockShardEntity extends Entity {
    private static final int MODE_BALLISTIC = 0;
    private static final int MODE_ORBIT = 1;
    private static final int MODE_CRYSTAL_ANCHOR = 2; // legacy saves only; discarded server-side
    private static final int MODE_GIANT_TOWER = 3;

    private static final EntityDataAccessor<BlockState> DATA_STATE =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.BLOCK_STATE);
    private static final EntityDataAccessor<Float> DATA_SPIN =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> DATA_MODE =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Optional<UUID>> DATA_OWNER =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.OPTIONAL_UUID);
    // Forge 1.20.1 has no DOUBLE entity-data serializer. Fixed-point LONG values preserve
    // all three sub-block coordinates (including old NBT doubles) without float drift.
    private static final double POSITION_SYNC_SCALE = 1_048_576.0D;
    private static final EntityDataAccessor<Long> DATA_CENTER_X =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Long> DATA_CENTER_Y =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Long> DATA_CENTER_Z =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Float> DATA_START_RADIUS =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_ORBIT_RADIUS =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_ORBIT_PHASE =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_ORBIT_SPEED =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_ORBIT_TILT =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_ORBIT_LIFT =
            SynchedEntityData.defineId(PrincessBlockShardEntity.class, EntityDataSerializers.FLOAT);

    private int age;

    public PrincessBlockShardEntity(EntityType<? extends PrincessBlockShardEntity> type, Level level) {
        super(type, level);
        setNoGravity(true);
    }

    @Override protected void defineSynchedData() {
        entityData.define(DATA_STATE, Blocks.STONE.defaultBlockState());
        entityData.define(DATA_SPIN, 0.0F);
        entityData.define(DATA_MODE, MODE_BALLISTIC);
        entityData.define(DATA_OWNER, Optional.empty());
        entityData.define(DATA_CENTER_X, 0L);
        entityData.define(DATA_CENTER_Y, 0L);
        entityData.define(DATA_CENTER_Z, 0L);
        entityData.define(DATA_START_RADIUS, 0.0F);
        entityData.define(DATA_ORBIT_RADIUS, 0.0F);
        entityData.define(DATA_ORBIT_PHASE, 0.0F);
        entityData.define(DATA_ORBIT_SPEED, 0.0F);
        entityData.define(DATA_ORBIT_TILT, 0.0F);
        entityData.define(DATA_ORBIT_LIFT, 0.0F);
    }

    /** Existing ballistic debris API. */
    public void configure(BlockState state, float spin) {
        entityData.set(DATA_MODE, MODE_BALLISTIC);
        entityData.set(DATA_OWNER, Optional.empty());
        entityData.set(DATA_STATE, state == null ? Blocks.STONE.defaultBlockState() : state);
        entityData.set(DATA_SPIN, Float.isFinite(spin) ? spin : 0.0F);
        age = 0;
    }

    /** A natural terrain block is pulled toward the tower, then locked into an inclined Saturn-like orbit. */
    public void configureOrbit(BlockState state, UUID owner, Vec3 start, Vec3 center,
                               float startRadius, float orbitRadius, float phase,
                               float angularSpeed, float tilt, float lift, float spin) {
        entityData.set(DATA_MODE, MODE_ORBIT);
        entityData.set(DATA_OWNER, Optional.ofNullable(owner));
        entityData.set(DATA_STATE, state == null ? Blocks.STONE.defaultBlockState() : state);
        entityData.set(DATA_SPIN, Float.isFinite(spin) ? spin : 0.0F);
        entityData.set(DATA_CENTER_X, encodeCoordinate(center.x));
        entityData.set(DATA_CENTER_Y, encodeCoordinate(center.y));
        entityData.set(DATA_CENTER_Z, encodeCoordinate(center.z));
        entityData.set(DATA_START_RADIUS, Math.max(0.0F, startRadius));
        entityData.set(DATA_ORBIT_RADIUS, Math.max(1.0F, orbitRadius));
        entityData.set(DATA_ORBIT_PHASE, phase);
        entityData.set(DATA_ORBIT_SPEED, Math.max(0.005F, Math.abs(angularSpeed)));
        entityData.set(DATA_ORBIT_TILT, Math.max(0.0F, tilt));
        entityData.set(DATA_ORBIT_LIFT, lift);
        setPos(start.x, start.y, start.z);
        setDeltaMovement(Vec3.ZERO);
        age = 0;
    }

    /** A slowly rotating, floating bespoke void crystal rendered by PrincessBlockShardRenderer. */
    public void configureCrystalAnchor(UUID owner, Vec3 position, float spin) {
        entityData.set(DATA_MODE, MODE_CRYSTAL_ANCHOR);
        entityData.set(DATA_OWNER, Optional.ofNullable(owner));
        entityData.set(DATA_STATE, net.teramods.alicemod.AliceMOD.PRINCESS_MATTER.get().defaultBlockState());
        entityData.set(DATA_SPIN, Float.isFinite(spin) ? spin : 0.85F);
        entityData.set(DATA_CENTER_X, encodeCoordinate(position.x));
        entityData.set(DATA_CENTER_Y, encodeCoordinate(position.y));
        entityData.set(DATA_CENTER_Z, encodeCoordinate(position.z));
        setPos(position.x, position.y, position.z);
        setDeltaMovement(Vec3.ZERO);
        age = 0;
    }

    public BlockState getDisplayState() { return entityData.get(DATA_STATE); }
    public float getSpin() { return entityData.get(DATA_SPIN); }
    public int getMode() { return entityData.get(DATA_MODE); }
    public UUID getOwnerActorId() { return entityData.get(DATA_OWNER).orElse(null); }
    public boolean isCrystalAnchor() { return getMode() == MODE_CRYSTAL_ANCHOR; }
    public boolean isGiantTowerAnchor() { return getMode() == MODE_GIANT_TOWER; }

    /** One render-only centerpiece; its geometry and orbiting crystals are batched client-side. */
    public void configureGiantTowerAnchor(UUID owner, Vec3 basePosition) {
        entityData.set(DATA_MODE, MODE_GIANT_TOWER);
        entityData.set(DATA_OWNER, Optional.ofNullable(owner));
        entityData.set(DATA_STATE, net.teramods.alicemod.AliceMOD.PRINCESS_MATTER.get().defaultBlockState());
        entityData.set(DATA_SPIN, 0.0F);
        setPos(basePosition.x, basePosition.y, basePosition.z);
        setDeltaMovement(Vec3.ZERO);
        age = 0;
    }

    @Override public void tick() {
        super.tick();
        age++;
        int mode = getMode();
        // Retire the old per-small-tower crystal/orbit actors. Their underlying block landmarks
        // are untouched; the new giant tower is represented by one MODE_GIANT_TOWER anchor.
        if (!level().isClientSide && (mode == MODE_ORBIT || mode == MODE_CRYSTAL_ANCHOR)) {
            discard();
            return;
        }
        if (mode == MODE_GIANT_TOWER && !level().isClientSide && age % 20 == 0
                && getOwnerActorId() != null && level() instanceof ServerLevel server
                && !net.teramods.alicemod.sovereign.NamelessPrincessAuthority.isPresent(server, getOwnerActorId())) {
            discard();
            return;
        }
        if (mode == MODE_GIANT_TOWER) {
            setDeltaMovement(Vec3.ZERO);
            setYRot(0.0F);
            setXRot(0.0F);
            return;
        }
        if (mode == MODE_CRYSTAL_ANCHOR) {
            double x = decodeCoordinate(entityData.get(DATA_CENTER_X));
            double y = decodeCoordinate(entityData.get(DATA_CENTER_Y)) + Math.sin(age * 0.065D) * 0.22D;
            double z = decodeCoordinate(entityData.get(DATA_CENTER_Z));
            setPos(x, y, z);
            setYRot(age * getSpin());
            setXRot((float) (Math.sin(age * 0.041D) * 10.0D));
            return;
        }
        if (mode == MODE_ORBIT) {
            double centerX = decodeCoordinate(entityData.get(DATA_CENTER_X));
            double centerY = decodeCoordinate(entityData.get(DATA_CENTER_Y));
            double centerZ = decodeCoordinate(entityData.get(DATA_CENTER_Z));
            double startRadius = entityData.get(DATA_START_RADIUS);
            double targetRadius = entityData.get(DATA_ORBIT_RADIUS);
            double suction = Math.min(1.0D, age / 18.0D);
            suction = suction * suction * (3.0D - 2.0D * suction);
            double sling = Math.min(1.0D, Math.max(0.0D, (age - 18.0D) / 24.0D));
            sling = sling * sling * (3.0D - 2.0D * sling);
            // First the fragment is visibly dragged toward the tower core, then it is
            // flung outward into the inclined permanent orbit like a captured debris ring.
            double coreRadius = 1.55D;
            double radius = age <= 18 ? startRadius + (coreRadius - startRadius) * suction
                    : coreRadius + (targetRadius - coreRadius) * sling;
            double angle = entityData.get(DATA_ORBIT_PHASE) + age * entityData.get(DATA_ORBIT_SPEED);
            double tilt = entityData.get(DATA_ORBIT_TILT);
            double lift = entityData.get(DATA_ORBIT_LIFT);
            double x = centerX + Math.cos(angle) * radius;
            double z = centerZ + Math.sin(angle) * radius;
            double y = centerY + 1.0D + lift * sling
                    + Math.sin(angle * 1.65D + entityData.get(DATA_ORBIT_PHASE)) * tilt * (0.28D + 0.72D * sling);
            setPos(x, y, z);
            setYRot((float) (angle * 57.2957795D) + age * getSpin());
            setXRot((float) (Math.sin(angle * 1.23D) * 24.0D + Math.cos(age * 0.08D) * 9.0D));
            return;
        }

        if (age >= 54) { if (!level().isClientSide) discard(); return; }
        Vec3 velocity = getDeltaMovement();
        if (!level().isClientSide) {
            velocity = velocity.add(0.0D, -0.012D, 0.0D).scale(0.985D);
            if (horizontalCollision || verticalCollision) velocity = velocity.scale(-0.38D);
            move(MoverType.SELF, velocity);
            setDeltaMovement(velocity);
        }
        setYRot(getYRot() + getSpin());
        setXRot(getXRot() + getSpin() * 0.63F);
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        age = Math.max(0, tag.getInt("Age"));
        int mode = Math.max(MODE_BALLISTIC, Math.min(MODE_GIANT_TOWER, tag.getInt("Mode")));
        entityData.set(DATA_MODE, mode);
        if (tag.hasUUID("Owner")) entityData.set(DATA_OWNER, Optional.of(tag.getUUID("Owner")));
        if (tag.contains("DisplayBlock")) entityData.set(DATA_STATE, readBlockState(tag));
        if (tag.contains("Spin")) entityData.set(DATA_SPIN, tag.getFloat("Spin"));
        if (mode == MODE_ORBIT || mode == MODE_CRYSTAL_ANCHOR) {
            entityData.set(DATA_CENTER_X, encodeCoordinate(tag.getDouble("CenterX")));
            entityData.set(DATA_CENTER_Y, encodeCoordinate(tag.getDouble("CenterY")));
            entityData.set(DATA_CENTER_Z, encodeCoordinate(tag.getDouble("CenterZ")));
        }
        if (mode == MODE_ORBIT) {
            entityData.set(DATA_START_RADIUS, tag.getFloat("StartRadius"));
            entityData.set(DATA_ORBIT_RADIUS, tag.getFloat("OrbitRadius"));
            entityData.set(DATA_ORBIT_PHASE, tag.getFloat("OrbitPhase"));
            entityData.set(DATA_ORBIT_SPEED, tag.getFloat("OrbitSpeed"));
            entityData.set(DATA_ORBIT_TILT, tag.getFloat("OrbitTilt"));
            entityData.set(DATA_ORBIT_LIFT, tag.getFloat("OrbitLift"));
        }
        if (mode == MODE_CRYSTAL_ANCHOR && !tag.contains("DisplayBlock")) {
            entityData.set(DATA_STATE, net.teramods.alicemod.AliceMOD.PRINCESS_MATTER.get().defaultBlockState());
        }
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("Age", age);
        tag.putInt("Mode", getMode());
        if (getOwnerActorId() != null) tag.putUUID("Owner", getOwnerActorId());
        tag.putFloat("Spin", getSpin());
        writeBlockState(tag, getDisplayState());
        if (getMode() == MODE_ORBIT || isCrystalAnchor()) {
            tag.putDouble("CenterX", decodeCoordinate(entityData.get(DATA_CENTER_X)));
            tag.putDouble("CenterY", decodeCoordinate(entityData.get(DATA_CENTER_Y)));
            tag.putDouble("CenterZ", decodeCoordinate(entityData.get(DATA_CENTER_Z)));
        }
        if (getMode() == MODE_ORBIT) {
            tag.putFloat("StartRadius", entityData.get(DATA_START_RADIUS));
            tag.putFloat("OrbitRadius", entityData.get(DATA_ORBIT_RADIUS));
            tag.putFloat("OrbitPhase", entityData.get(DATA_ORBIT_PHASE));
            tag.putFloat("OrbitSpeed", entityData.get(DATA_ORBIT_SPEED));
            tag.putFloat("OrbitTilt", entityData.get(DATA_ORBIT_TILT));
            tag.putFloat("OrbitLift", entityData.get(DATA_ORBIT_LIFT));
        }
    }

    private static long encodeCoordinate(double value) {
        if (!Double.isFinite(value)) return 0L;
        double scaled = value * POSITION_SYNC_SCALE;
        if (scaled >= Long.MAX_VALUE) return Long.MAX_VALUE;
        if (scaled <= Long.MIN_VALUE) return Long.MIN_VALUE;
        return Math.round(scaled);
    }

    private static double decodeCoordinate(long value) {
        return value / POSITION_SYNC_SCALE;
    }

    private static void writeBlockState(CompoundTag tag, BlockState state) {
        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        tag.putString("DisplayBlock", key.toString());
        CompoundTag properties = new CompoundTag();
        for (Property<?> property : state.getProperties()) writeProperty(properties, state, property);
        tag.put("DisplayProperties", properties);
    }

    private static <T extends Comparable<T>> void writeProperty(CompoundTag tag, BlockState state, Property<T> property) {
        tag.putString(property.getName(), property.getName(state.getValue(property)));
    }

    private static BlockState readBlockState(CompoundTag tag) {
        ResourceLocation key = ResourceLocation.tryParse(tag.getString("DisplayBlock"));
        if (key == null) return Blocks.STONE.defaultBlockState();
        Block block = BuiltInRegistries.BLOCK.get(key);
        BlockState state = block.defaultBlockState();
        CompoundTag properties = tag.getCompound("DisplayProperties");
        for (Property<?> property : state.getProperties()) {
            if (properties.contains(property.getName())) state = applyProperty(state, property, properties.getString(property.getName()));
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(parsed -> state.setValue(property, parsed)).orElse(state);
    }

    @Override public net.minecraft.world.phys.AABB getBoundingBoxForCulling() {
        if (isGiantTowerAnchor()) return new net.minecraft.world.phys.AABB(getX() - 30.0D, getY() - 4.0D, getZ() - 30.0D,
                getX() + 30.0D, getY() + 188.0D, getZ() + 30.0D);
        if (isCrystalAnchor()) return new net.minecraft.world.phys.AABB(getX() - 9.0D, getY() - 56.0D, getZ() - 9.0D,
                getX() + 9.0D, getY() + 10.0D, getZ() + 9.0D);
        return super.getBoundingBoxForCulling();
    }
    @Override public boolean shouldRenderAtSqrDistance(double distance) {
        return isGiantTowerAnchor() ? distance < 384.0D * 384.0D
                : isCrystalAnchor() || super.shouldRenderAtSqrDistance(distance);
    }
    @Override public boolean isPickable() { return false; }
    @Override public boolean hurt(net.minecraft.world.damagesource.DamageSource source, float amount) { return false; }
    @Override public Packet<ClientGamePacketListener> getAddEntityPacket() { return NetworkHooks.getEntitySpawningPacket(this); }
}
