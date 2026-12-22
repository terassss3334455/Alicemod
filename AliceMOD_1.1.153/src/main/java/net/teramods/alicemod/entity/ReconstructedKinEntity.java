package net.teramods.alicemod.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.util.PrincessCombat;
import net.teramods.alicemod.sovereign.NamelessPrincessAuthority;
import net.teramods.alicemod.util.PrincessProjectileEntity;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.AnimationState;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.util.GeckoLibUtil;

import java.util.Comparator;
import java.util.UUID;

/** Independent mechanical guard unit created when a creature is reconstituted by the Princess. */
public final class ReconstructedKinEntity extends Monster implements GeoEntity {
    public static final int ACTION_TRANSFORM = 0;
    public static final int ACTION_HOVER = 1;
    public static final int ACTION_BURROW = 2;
    public static final int ACTION_TENTACLE_BIND = 3;
    public static final int ACTION_CORE_BEAM = 4;
    private static final EntityDataAccessor<Integer> DATA_ACTION = SynchedEntityData.defineId(ReconstructedKinEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_ACTION_TICKS = SynchedEntityData.defineId(ReconstructedKinEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_TRANSFORM_TICKS = SynchedEntityData.defineId(ReconstructedKinEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DATA_AIM_YAW = SynchedEntityData.defineId(ReconstructedKinEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_AIM_PITCH = SynchedEntityData.defineId(ReconstructedKinEntity.class, EntityDataSerializers.FLOAT);

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private UUID princessUuid;
    private int cooldown = 36;
    private boolean underground;
    private boolean attackApplied;
    private static final java.util.Random RANDOM = new java.util.Random();

    public ReconstructedKinEntity(EntityType<? extends ReconstructedKinEntity> type, Level level) {
        super(type, level);
        setNoAi(true);
        setNoGravity(true);
        setPersistenceRequired();
        setCanPickUpLoot(false);
        entityData.set(DATA_ACTION, ACTION_TRANSFORM);
        entityData.set(DATA_TRANSFORM_TICKS, 42);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 2_400.0D)
                .add(Attributes.ARMOR, 160.0D)
                .add(Attributes.ARMOR_TOUGHNESS, 75.0D)
                .add(Attributes.ATTACK_DAMAGE, 320.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.42D)
                .add(Attributes.FOLLOW_RANGE, 96.0D)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.95D);
    }

    @Override protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(DATA_ACTION, ACTION_TRANSFORM);
        entityData.define(DATA_ACTION_TICKS, 0);
        entityData.define(DATA_TRANSFORM_TICKS, 42);
        entityData.define(DATA_AIM_YAW, 0.0F);
        entityData.define(DATA_AIM_PITCH, 0.0F);
    }

    public void setPrincessUuid(UUID uuid) { princessUuid = uuid; }
    public UUID getPrincessUuid() { return princessUuid; }
    public int getAction() { return entityData.get(DATA_ACTION); }
    public int getActionTicks() { return entityData.get(DATA_ACTION_TICKS); }
    public int getTransformTicks() { return entityData.get(DATA_TRANSFORM_TICKS); }
    public float getAimYaw() { return entityData.get(DATA_AIM_YAW); }
    public float getAimPitch() { return entityData.get(DATA_AIM_PITCH); }

    private void setAction(int action) {
        entityData.set(DATA_ACTION, action);
        entityData.set(DATA_ACTION_TICKS, 0);
        attackApplied = false;
    }

    @Override public void tick() {
        super.tick();
        setNoGravity(true);
        if (level().isClientSide || !(level() instanceof ServerLevel server)) return;
        int action = getAction();
        int ticks = getActionTicks() + 1;
        entityData.set(DATA_ACTION_TICKS, ticks);
        if (getTransformTicks() > 0) {
            entityData.set(DATA_TRANSFORM_TICKS, getTransformTicks() - 1);
            setDeltaMovement(new Vec3(0.0D, Math.sin(tickCount * 0.22D) * 0.012D, 0.0D));
            move(MoverType.SELF, getDeltaMovement());
            return;
        }

        if (princessUuid == null || !NamelessPrincessAuthority.isPresent(server, princessUuid)) {
            discard();
            return;
        }
        LivingEntity target = NamelessPrincessAuthority.currentTarget(server, princessUuid);
        if (target == null || !target.isAlive() || PrincessCombat.isFriendly(this, target)) target = findHostile(server);
        if (target == null) return;
        setTarget(target);
        face(target);
        double distance = distanceTo(target);

        switch (action) {
            case ACTION_TRANSFORM -> setAction(ACTION_HOVER);
            case ACTION_BURROW -> {
                underground = true;
                setInvisible(true);
                noPhysics = true;
                Vec3 toward = target.position().subtract(position()).normalize();
                Vec3 nextVelocity = toward.scale(0.45D).add(0.0D, 0.012D, 0.0D);
                Vec3 nextPosition = position().add(nextVelocity);
                if (server.hasChunkAt(net.minecraft.core.BlockPos.containing(nextPosition))) {
                    setDeltaMovement(nextVelocity);
                    move(MoverType.SELF, nextVelocity);
                } else {
                    setDeltaMovement(Vec3.ZERO);
                }
                if (ticks % 5 == 0) {
                    server.sendParticles(net.minecraft.core.particles.ParticleTypes.CRIT,
                            getX(), getY() + 0.06D, getZ(), 8, 1.0D, 0.025D, 1.0D, 0.025D);
                }
                if (ticks >= 30) {
                    Vec3 pop = target.position().add(0.0D, 0.1D, 0.0D);
                    if (server.hasChunkAt(net.minecraft.core.BlockPos.containing(pop))) {
                        setPos(pop.x, pop.y, pop.z);
                        setInvisible(false);
                        noPhysics = false;
                        underground = false;
                        server.playSound(null, net.minecraft.core.BlockPos.containing(pop),
                                AliceMOD.PRINCESS_KIN_ERUPT.get(), net.minecraft.sounds.SoundSource.HOSTILE, 1.7F, 0.78F);
                        setAction(ACTION_TENTACLE_BIND);
                    } else {
                        noPhysics = false;
                        setInvisible(false);
                        underground = false;
                        setAction(ACTION_HOVER);
                    }
                }
            }
            case ACTION_TENTACLE_BIND -> {
                if ((ticks == 10 || ticks == 19 || ticks == 28) && distance <= 10.0D && hasLineOfSight(target)) {
                    // The binding lash is an erasure-class hit, not a high-damage vanilla strike.
                    PrincessCombat.erase(target, this, true);
                    server.playSound(null, net.minecraft.core.BlockPos.containing(target.position()),
                            AliceMOD.PRINCESS_KIN_LASH.get(), net.minecraft.sounds.SoundSource.HOSTILE, 1.0F, 0.75F + RANDOM.nextFloat() * 0.18F);
                }
                if (ticks >= 40) { cooldown = 58; setAction(ACTION_HOVER); }
            }
            case ACTION_CORE_BEAM -> {
                Vec3 direction = target.getEyePosition().subtract(getEyePosition()).normalize();
                entityData.set(DATA_AIM_YAW, (float) Mth.atan2(direction.z, direction.x) * Mth.RAD_TO_DEG - 90.0F);
                entityData.set(DATA_AIM_PITCH, (float) -Mth.atan2(direction.y,
                        Math.sqrt(direction.x * direction.x + direction.z * direction.z)) * Mth.RAD_TO_DEG);
                if (ticks == 24 && !attackApplied) {
                    attackApplied = true;
                    server.playSound(null, net.minecraft.core.BlockPos.containing(position()),
                            AliceMOD.PRINCESS_KIN_CORE.get(), net.minecraft.sounds.SoundSource.HOSTILE, 2.3F, 0.66F);
                }
                if (ticks >= 24 && ticks <= 48 && ticks % 5 == 0 && distance <= 38.0D) {
                    // A sustained core lance: line-of-sight and a narrow swept cylinder are checked server-side.
                    Vec3 start = getEyePosition().add(direction.scale(1.25D));
                    Vec3 end = start.add(direction.scale(38.0D));
                    var blockHit = server.clip(new net.minecraft.world.level.ClipContext(start, end,
                            net.minecraft.world.level.ClipContext.Block.COLLIDER,
                            net.minecraft.world.level.ClipContext.Fluid.NONE, this));
                    double max = blockHit.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                            ? 38.0D : start.distanceTo(blockHit.getLocation());
                    for (Entity candidate : server.getEntities(this, new AABB(start, end).inflate(1.7D),
                            e -> e instanceof LivingEntity living && !PrincessCombat.isFriendly(this, living))) {
                        Vec3 delta = candidate.getBoundingBox().getCenter().subtract(start);
                        double along = delta.dot(direction);
                        if (along < 0.0D || along > max) continue;
                        if (delta.subtract(direction.scale(along)).lengthSqr() <= 1.9D * 1.9D) {
                            PrincessCombat.erase((LivingEntity) candidate, this, true);
                        }
                    }
                }
                if (ticks >= 52) { cooldown = 82; setAction(ACTION_HOVER); }
            }
            default -> {
                cooldown = Math.max(0, cooldown - 1);
                if (distance > 38.0D) {
                    // Do not enter a beam charge that cannot reach the target; close the gap first.
                    approachTarget(server, target, 0.30D);
                } else if (distance > 22.0D) {
                    if (cooldown <= 0) setAction(ACTION_CORE_BEAM);
                    else if (cooldown <= 6) setAction(ACTION_BURROW);
                    else approachTarget(server, target, 0.24D);
                } else if (distance > 9.0D) {
                    if (cooldown <= 6) setAction(ACTION_BURROW);
                    else approachTarget(server, target, 0.24D);
                } else if (cooldown <= 0) {
                    setAction(ACTION_TENTACLE_BIND);
                } else {
                    setDeltaMovement(getDeltaMovement().scale(0.68D));
                }
            }
        }
        if (action != ACTION_BURROW && !underground && getDeltaMovement().lengthSqr() > 1.0E-5D) {
            move(MoverType.SELF, getDeltaMovement());
            setDeltaMovement(getDeltaMovement().scale(0.78D));
        }
    }

    private void approachTarget(ServerLevel server, LivingEntity target, double speed) {
        Vec3 movement = target.position().subtract(position()).normalize().scale(speed);
        Vec3 next = position().add(getDeltaMovement().scale(0.7D)).add(movement);
        if (server.hasChunkAt(net.minecraft.core.BlockPos.containing(next))) {
            setDeltaMovement(getDeltaMovement().scale(0.7D).add(movement));
            move(MoverType.SELF, getDeltaMovement());
        } else {
            setDeltaMovement(Vec3.ZERO);
        }
    }

    private LivingEntity findHostile(ServerLevel server) {
        return server.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(64.0D),
                candidate -> candidate != this && candidate.isAlive()
                        && !PrincessCombat.isFriendly(this, candidate))
                .stream().min(Comparator.comparingDouble(this::distanceToSqr)).orElse(null);
    }

    private void face(LivingEntity target) {
        Vec3 delta = target.position().subtract(position());
        float yaw = (float) (Mth.atan2(delta.z, delta.x) * Mth.RAD_TO_DEG) - 90.0F;
        float pitch = (float) (-Mth.atan2(delta.y, Math.sqrt(delta.x * delta.x + delta.z * delta.z)) * Mth.RAD_TO_DEG);
        setYRot(yaw); yBodyRot = yHeadRot = yaw; setXRot(pitch);
        entityData.set(DATA_AIM_YAW, yaw); entityData.set(DATA_AIM_PITCH, pitch);
    }

    @Override public boolean isAlliedTo(Entity entity) {
        if (entity == this) return true;
        return entity instanceof ReconstructedKinEntity other && princessUuid != null && princessUuid.equals(other.princessUuid)
                || super.isAlliedTo(entity);
    }

    @Override public boolean hurt(DamageSource source, float amount) {
        if (source.getEntity() instanceof ReconstructedKinEntity other
                && princessUuid != null && princessUuid.equals(other.princessUuid)) return false;
        return super.hurt(source, amount);
    }

    @Override protected void registerGoals() {}

    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "kin_pose", 2, this::animationPredicate));
    }

    private <T extends GeoEntity> software.bernie.geckolib.core.object.PlayState animationPredicate(AnimationState<T> state) {
        AnimationController<T> controller = state.getController();
        if (getTransformTicks() > 0 || getAction() == ACTION_TRANSFORM) controller.setAnimation(RawAnimation.begin().thenLoop("transform"));
        else if (getAction() == ACTION_BURROW) controller.setAnimation(RawAnimation.begin().thenLoop("burrow"));
        else if (getAction() == ACTION_TENTACLE_BIND) controller.setAnimation(RawAnimation.begin().thenLoop("lash"));
        else if (getAction() == ACTION_CORE_BEAM) controller.setAnimation(RawAnimation.begin().thenLoop("core_beam"));
        else controller.setAnimation(RawAnimation.begin().thenLoop("hover"));
        return software.bernie.geckolib.core.object.PlayState.CONTINUE;
    }

    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (princessUuid != null) tag.putUUID("PrincessOwner", princessUuid);
        tag.putInt("KinCooldown", cooldown);
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.hasUUID("PrincessOwner")) princessUuid = tag.getUUID("PrincessOwner");
        cooldown = tag.getInt("KinCooldown");
        if (getAction() != ACTION_BURROW) setInvisible(false);
    }
}
