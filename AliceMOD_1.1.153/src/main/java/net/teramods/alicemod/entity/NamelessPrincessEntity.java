package net.teramods.alicemod.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.sovereign.NamelessPrincessAuthority;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.core.object.PlayState;
import software.bernie.geckolib.util.GeckoLibUtil;

/**
 * Client-local GeckoLib render carrier for the Nameless Princess Actor.
 *
 * This is deliberately only an Entity-shaped renderer adapter because GeckoLib's
 * GeoEntityRenderer expects one. It is NEVER added to a ClientLevel or ServerLevel,
 * is never network-spawned, is never a combat participant, and contains no health,
 * damage, alive/dead, death, revival, boss AI, or ownership-of-presence state.
 * The actual Princess exists only in PrincessPresenceSavedData and is advanced by
 * NamelessPrincessAuthority on the dedicated server tick.
 */
public final class NamelessPrincessEntity extends Entity implements GeoEntity {
    public static final int ACTION_IDLE = NamelessPrincessAuthority.ACTION_IDLE;
    public static final int ACTION_RIFT_CHARGE = NamelessPrincessAuthority.ACTION_RIFT_CHARGE;
    public static final int ACTION_RIFT_BEAM = NamelessPrincessAuthority.ACTION_RIFT_BEAM;
    public static final int ACTION_VOID_FALL = NamelessPrincessAuthority.ACTION_VOID_FALL;
    public static final int ACTION_ELEMENTAL_CIRCLES = NamelessPrincessAuthority.ACTION_ELEMENTAL_CIRCLES;
    public static final int ACTION_DANMAKU = NamelessPrincessAuthority.ACTION_DANMAKU;
    public static final int ACTION_METEOR = NamelessPrincessAuthority.ACTION_METEOR;
    public static final int ACTION_TELEPORT = NamelessPrincessAuthority.ACTION_TELEPORT;
    public static final int ACTION_RECONSTRUCTION = NamelessPrincessAuthority.ACTION_RECONSTRUCTION;
    public static final int ACTION_VOID_CASCADE = NamelessPrincessAuthority.ACTION_VOID_CASCADE;
    public static final int ACTION_GRAVITY_WELL = NamelessPrincessAuthority.ACTION_GRAVITY_WELL;
    public static final int ACTION_NULL_LATTICE = NamelessPrincessAuthority.ACTION_NULL_LATTICE;

    private static final EntityDataAccessor<Integer> DATA_ACTION = SynchedEntityData.defineId(NamelessPrincessEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_ACTION_TICKS = SynchedEntityData.defineId(NamelessPrincessEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DATA_AIM_X = SynchedEntityData.defineId(NamelessPrincessEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_AIM_Y = SynchedEntityData.defineId(NamelessPrincessEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_AIM_Z = SynchedEntityData.defineId(NamelessPrincessEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> DATA_PHASE = SynchedEntityData.defineId(NamelessPrincessEntity.class, EntityDataSerializers.INT);

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private String activeAnimation = "idle";

    public NamelessPrincessEntity(EntityType<? extends NamelessPrincessEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
        setNoGravity(true);
        setInvulnerable(true);
    }

    @Override protected void defineSynchedData() {
        entityData.define(DATA_ACTION, ACTION_IDLE);
        entityData.define(DATA_ACTION_TICKS, 0);
        entityData.define(DATA_AIM_X, 0.0F);
        entityData.define(DATA_AIM_Y, 0.0F);
        entityData.define(DATA_AIM_Z, 1.0F);
        entityData.define(DATA_PHASE, 1);
    }

    public int getAction() { return entityData.get(DATA_ACTION); }
    public int getActionTicks() { return entityData.get(DATA_ACTION_TICKS); }
    public int getPhase() { return entityData.get(DATA_PHASE); }
    public Vec3 getAimDirection() {
        Vec3 aim = new Vec3(entityData.get(DATA_AIM_X), entityData.get(DATA_AIM_Y), entityData.get(DATA_AIM_Z));
        return aim.lengthSqr() < 1.0E-6D ? new Vec3(0, 0, 1) : aim.normalize();
    }

    /** Called only by the local model particle immediately before it renders. */
    public void setClientRenderState(int action, int actionTicks, int phase, long logicalAge,
                                     double x, double y, double z, float yaw, float pitch) {
        if (!level().isClientSide) return;
        entityData.set(DATA_ACTION, Math.max(ACTION_IDLE, Math.min(ACTION_NULL_LATTICE, action)));
        entityData.set(DATA_ACTION_TICKS, Math.max(0, actionTicks));
        entityData.set(DATA_PHASE, Math.max(1, Math.min(3, phase)));
        double yr = Math.toRadians(yaw);
        double pr = Math.toRadians(pitch);
        double cp = Math.cos(pr);
        entityData.set(DATA_AIM_X, (float)(-Math.sin(yr) * cp));
        entityData.set(DATA_AIM_Y, (float)(-Math.sin(pr)));
        entityData.set(DATA_AIM_Z, (float)(Math.cos(yr) * cp));
        setPos(x, y, z);
        setYRot(yaw);
        setXRot(pitch);
        yRotO = yaw;
        xRotO = pitch;
        tickCount = (int)Math.max(0L, Math.min(Integer.MAX_VALUE, logicalAge));
    }

    @Override public void tick() {
        // Client carrier is not world-ticked; this is a fail-closed guard if a third-party mod adds it.
        if (!level().isClientSide) discard();
    }

    // This carrier is never persisted: the canonical presence record is SavedData + the independent Actor store.
    @Override protected void addAdditionalSaveData(CompoundTag tag) { }
    @Override protected void readAdditionalSaveData(CompoundTag tag) { }

    @Override public boolean hurt(DamageSource source, float amount) { return false; }
    @Override public boolean isPickable() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean canBeCollidedWith() { return false; }
    @Override public boolean isAttackable() { return false; }
    @Override public boolean isInvulnerableTo(DamageSource source) { return true; }
    @Override public boolean shouldRenderAtSqrDistance(double distance) { return true; }

    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "sovereign_pose", 0, state -> {
            // Every clip below exists in Alice's original alice.animation.json.
            // The princess VFX communicate the sovereign abilities; Alice's own body
            // keeps the recognizable source-model motions instead of a replacement rig.
            String next = switch (getAction()) {
                case ACTION_RIFT_CHARGE -> "charge2";
                case ACTION_RIFT_BEAM -> "shot3";
                case ACTION_VOID_FALL -> "shot2";
                case ACTION_ELEMENTAL_CIRCLES -> "charge";
                case ACTION_DANMAKU -> "shot";
                case ACTION_METEOR -> "shot2";
                case ACTION_TELEPORT -> "setpose";
                case ACTION_RECONSTRUCTION -> "walkbattle";
                case ACTION_VOID_CASCADE -> "shot2";
                case ACTION_GRAVITY_WELL -> "charge2";
                case ACTION_NULL_LATTICE -> "shot3";
                default -> "idle";
            };
            AnimationController<?> controller = state.getController();
            if (!next.equals(activeAnimation)) {
                activeAnimation = next;
                controller.forceAnimationReset();
            }
            RawAnimation animation = switch (next) {
                case "charge2" -> RawAnimation.begin().thenPlay("charge2");
                case "shot3" -> RawAnimation.begin().thenPlay("shot3");
                case "shot2" -> RawAnimation.begin().thenPlay("shot2");
                case "charge" -> RawAnimation.begin().thenPlay("charge");
                case "shot" -> RawAnimation.begin().thenPlay("shot");
                case "setpose" -> RawAnimation.begin().thenPlay("setpose");
                case "walkbattle" -> RawAnimation.begin().thenLoop("walkbattle");
                default -> RawAnimation.begin().thenLoop("idle");
            };
            return state.setAndContinue(animation);
        }));
    }

    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
}
