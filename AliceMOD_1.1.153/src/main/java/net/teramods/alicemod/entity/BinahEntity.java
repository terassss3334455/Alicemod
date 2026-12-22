package net.teramods.alicemod.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.entity.PartEntity;
import net.minecraftforge.event.ForgeEventFactory;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.AnimationState;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.util.GeckoLibUtil;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.sovereign.SovereignDamageSystem;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Binah — a world-scale, stationary raid boss using the user's original 582-bone model.
 * The visible mesh and the multipart hit volumes share the same model-space transform.
 */
public final class BinahEntity extends Monster implements GeoEntity {
    /** Vanilla MAX_HEALTH is capped at 1024 by RangedAttribute; Binah deliberately bypasses that cap. */
    public static final float BINAH_MAX_HEALTH = 35000.0F;
    /** First and intermediate forms cannot be damaged below 50% until the final form is active. */
    private static final float PHASE_TRANSITION_HEALTH = BINAH_MAX_HEALTH * 0.5F;
    /** Groggy is accumulated from actual health damage equal to 10% of Binah's maximum health. */
    private static final float GROGGY_REQUIRED_DAMAGE = BINAH_MAX_HEALTH * 0.10F;
    private static final int GROGGY_FULL = 1000;
    public static final double LASER_RANGE = 180.0D;
    /** The super beam remains active for a full ten seconds after the muzzle discharge. */
    public static final double SUPER_BEAM_RANGE = 220.0D;
    public static final int SUPER_BEAM_DURATION_TICKS = 200;
    public static final int SUPER_BEAM_CHARGE_TICKS = 50;
    public static final double SUPER_BEAM_DAMAGE_RADIUS = 10.25D;
    private static final int SUPER_BEAM_MAX_BLOCKS_PER_TICK = 320;
    public static final double MISSILE_TARGET_RANGE = 160.0D;
    public static final double SANDSTORM_RADIUS = 112.0D;
    public static final double ROAR_RADIUS = 36.0D;
    public static final int ACTION_IDLE = 0;
    public static final int ACTION_EMERGE = 1;
    public static final int ACTION_BURROW = 2;
    public static final int ACTION_ROAR = 3;
    public static final int ACTION_LASER_CHARGE = 4;
    public static final int ACTION_LASER_FIRE = 5;
    public static final int ACTION_MISSILE_LOCK = 6;
    public static final int ACTION_MISSILE_TRAVEL = 7;
    public static final int ACTION_SANDSTORM = 8;
    public static final int ACTION_STUN = 9;
    public static final int ACTION_SUPER_BEAM_CHARGE = 10;
    public static final int ACTION_SUPER_BEAM = 11;

    public static final float MODEL_SCALE = 0.5F;
    public static final float ROOT_MODEL_OFFSET_PIXELS = 72.0F; // visible_bounds_offset Y=4.5 at 0.5 model scale
    // The original Bedrock model is authored around bone582's non-zero pivot. The renderer
    // translates that pivot to the entity anchor; server hitboxes are stored in the same space.
    public static final float ROOT_MODEL_POS_X_PIXELS = 232.65017F;
    public static final float ROOT_MODEL_POS_Y_PIXELS = 113.94858F;
    public static final float ROOT_MODEL_POS_Z_PIXELS = -17.22362F;
    private static final float PART_GROUND_CLIP = 0.10F;
    private static final float PLATE_DURABILITY = 900.0F;
    private static final double BOSSBAR_RANGE = 192.0D;
    /** A non-player aggressor remains on Binah's threat list for 45 seconds. */
    private static final int AGGRESSOR_MEMORY_TICKS = 20 * 45;

    private static final EntityDataAccessor<Integer> DATA_ACTION = SynchedEntityData.defineId(BinahEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_ACTION_TICKS = SynchedEntityData.defineId(BinahEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_PHASE = SynchedEntityData.defineId(BinahEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_BROKEN_LOW = SynchedEntityData.defineId(BinahEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_BROKEN_HIGH = SynchedEntityData.defineId(BinahEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_GROGGY = SynchedEntityData.defineId(BinahEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<CompoundTag> DATA_BEAM = SynchedEntityData.defineId(BinahEntity.class, EntityDataSerializers.COMPOUND_TAG);
    private static final EntityDataAccessor<CompoundTag> DATA_MISSILE_TARGETS = SynchedEntityData.defineId(BinahEntity.class, EntityDataSerializers.COMPOUND_TAG);
    private static final EntityDataAccessor<CompoundTag> DATA_SANDSTORM_TARGETS = SynchedEntityData.defineId(BinahEntity.class, EntityDataSerializers.COMPOUND_TAG);

    /** Lower the neck/head joint by three Minecraft blocks (96 original model pixels at 0.5 scale). */
    public static final float HEAD_NECK_DROP_PIXELS = 96.0F;

    // 1 = Azilt's Light, 2 = guided missiles, 3 = Purification Storm, 4 = roar shockwave.
    // Every form uses all four mechanics; the final form chains them more aggressively.
    private static final int[][] ATTACK_PATTERNS = {
            // Every form receives the five signature attacks, including the ten-second super beam.
            {1, 2, 3, 4, 5},
            {1, 2, 5, 4, 3, 1, 2, 5},
            {1, 2, 3, 4, 5, 1, 2, 4, 3, 5, 1}
    };

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private final BinahPart[] parts = new BinahPart[BinahHitboxLayout.SPECS.length];
    private final float[] plateDamage = new float[48];
    private final Set<UUID> laserHitTargets = new HashSet<>();
    /** Per-target cooldown prevents the ten-second beam from applying damage every game tick. */
    private final Map<UUID, Integer> superBeamTargetCooldowns = new HashMap<>();
    private final List<MissileTarget> missileTargets = new ArrayList<>();
    /** UUID -> server tick at which the temporary aggro expires. Players remain default targets. */
    private final Map<UUID, Integer> provokedTargets = new HashMap<>();
    private final ServerBossEvent bossEvent = new ServerBossEvent(
            Component.translatable("boss.alicemod.binah.title", Component.translatable("boss.alicemod.binah.phase.1"),
                    Component.translatable("boss.alicemod.binah.action.idle"), 0),
            BossEvent.BossBarColor.PURPLE, BossEvent.BossBarOverlay.PROGRESS);

    private int phase;
    private int attackSequenceIndex;
    private int attackCooldown = 80;
    private boolean initialSequenceStarted;
    private boolean phaseTransitionQueued;
    private Vec3 laserDirection = new Vec3(0, 0, 1);
    private Vec3 laserOrigin = Vec3.ZERO;
    private boolean missileImpactApplied;
    private long lastBossbarUpdate;

    public BinahEntity(EntityType<? extends BinahEntity> type, Level level) {
        super(type, level);
        // Initialize beyond vanilla's 1024 MAX_HEALTH attribute ceiling.
        setHealth(BINAH_MAX_HEALTH);
        setNoGravity(true);
        setPersistenceRequired();
        setCanPickUpLoot(false);
        for (int i = 0; i < parts.length; i++) {
            parts[i] = new BinahPart(this, i);
        }
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 1024.0D) // The vanilla attribute is capped; getAttributeValue below supplies the uncapped boss value.
                .add(Attributes.ARMOR, 30.0D)
                .add(Attributes.ARMOR_TOUGHNESS, 18.0D)
                .add(Attributes.ATTACK_DAMAGE, 0.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.0001D)
                .add(Attributes.FOLLOW_RANGE, 192.0D)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0D);
    }

    /**
     * Return an uncapped maximum-health attribute value for this boss only.
     * Other entities and the global vanilla attribute registry are left untouched.
     */
    @Override
    public double getAttributeValue(Attribute attribute) {
        if (attribute == Attributes.MAX_HEALTH) return BINAH_MAX_HEALTH;
        return super.getAttributeValue(attribute);
    }


    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(DATA_ACTION, ACTION_IDLE);
        entityData.define(DATA_ACTION_TICKS, 0);
        entityData.define(DATA_PHASE, 0);
        entityData.define(DATA_BROKEN_LOW, 0);
        entityData.define(DATA_BROKEN_HIGH, 0);
        entityData.define(DATA_GROGGY, 0);
        entityData.define(DATA_BEAM, new CompoundTag());
        entityData.define(DATA_MISSILE_TARGETS, new CompoundTag());
        entityData.define(DATA_SANDSTORM_TARGETS, new CompoundTag());
    }

    @Override
    protected void registerGoals() {
        // Binah is an arena-scale stationary raid boss. Its targeting and attack cadence are server-authored.
    }

    @Override
    public MobType getMobType() {
        return MobType.UNDEFINED;
    }

    @Override
    public boolean isMultipartEntity() {
        return true;
    }

    @Override
    public PartEntity<?>[] getParts() {
        return parts;
    }

    @Override
    public boolean isPickable() {
        // The tiny anchor entity is never a hit target; only visible model parts can be struck.
        return false;
    }

    @Override
    public boolean canBeCollidedWith() {
        return false;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public void knockback(double strength, double xRatio, double zRatio) {
        // Binah is terrain-anchored; only her model joints animate.
    }

    @Override
    public void push(Entity entity) {
        // Ignore entity collision impulses.
    }

    @Override
    public void push(double x, double y, double z) {
        // Ignore explosion/scripted push impulses.
    }

    @Override
    public boolean causeFallDamage(float distance, float multiplier, DamageSource source) {
        return false;
    }

    @Override
    public AABB getBoundingBoxForCulling() {
        // Render culling only: deliberately wider than the body; gameplay uses the mesh-derived parts.
        return new AABB(getX() - 48.0D, getY() - 18.0D, getZ() - 48.0D,
                getX() + 48.0D, getY() + 24.0D, getZ() + 48.0D);
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        // Projectiles are expected to collide with the precise BinahPart boxes and are handled
        // there. Vanilla melee and several modded damage paths instead call hurt() on this
        // LivingEntity parent; rejecting those unconditionally made Binah immune to them.
        if (level().isClientSide || !isAlive() || source == null || amount <= 0.0F) return false;
        Entity direct = source.getDirectEntity();
        if (direct instanceof Projectile) return false;

        Entity attacker = source.getEntity();
        if (attacker instanceof LivingEntity living) {
            Vec3 eye = living.getEyePosition();
            double reach = attacker instanceof Player player ? Math.max(0.0D, player.getEntityReach()) : 3.75D;
            Vec3 end = eye.add(living.getLookAngle().scale(reach));
            AABB attackRay = new AABB(eye, end).inflate(0.90D, 0.85D, 0.90D);
            if (hurtNearestExposedPart(attackRay, source, amount, eye)) return true;

            // Some AI / modded melee handlers submit the parent entity rather than the part
            // that their swing overlapped. Keep the fallback inside a strict close-combat box.
            AABB closeRange = living.getBoundingBox().inflate(reach, 2.65D, reach);
            if (hurtNearestExposedPart(closeRange, source, amount, eye)) return true;
        }

        // Explosion / magic / custom non-projectile sources may provide an impact position
        // without a LivingEntity attacker. Only forward damage when that position overlaps a
        // real exposed part; empty space and buried sections remain invulnerable.
        Vec3 impact = source.getSourcePosition();
        if (impact == null && direct != null) impact = direct.position();
        if (impact == null && attacker != null) impact = attacker.position();
        if (impact != null) {
            AABB impactArea = new AABB(impact, impact).inflate(1.35D, 1.35D, 1.35D);
            return hurtNearestExposedPart(impactArea, source, amount, impact);
        }
        return false;
    }

    public boolean isPartPickable(int index) {
        if (!isAlive() || index < 0 || index >= parts.length || getAction() == ACTION_BURROW
                || getAction() == ACTION_EMERGE && getActionTicks() < 18) return false;
        BinahHitboxLayout.Spec spec = BinahHitboxLayout.SPECS[index];
        if (spec.plateIndex() >= 0 && isPlateBroken(spec.plateIndex())) return false;
        AABB box = parts[index].getBoundingBox();
        return box.getXsize() > 0.025D && box.getYsize() > 0.04D && box.getZsize() > 0.025D
                && box.maxY > getY() + PART_GROUND_CLIP;
    }

    /** Returns the nearest exposed model part; the buried anchor is never used as an aim point. */
    @Nullable
    public BinahPart getNearestTargetablePart(Vec3 from) {
        BinahPart best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int i = 0; i < parts.length; i++) {
            if (!isPartPickable(i)) continue;
            BinahPart part = parts[i];
            AABB bounds = part.getBoundingBox();
            double distance = bounds.distanceToSqr(from);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = part;
            }
        }
        return best;
    }

    /** Nearest point on the currently visible model surface for ranged targeting. */
    public Vec3 getBestAimPoint(Vec3 from) {
        BinahPart part = getNearestTargetablePart(from);
        if (part == null) return getHeadPosition();
        AABB box = part.getBoundingBox();
        boolean inside = from.x >= box.minX && from.x <= box.maxX
                && from.y >= box.minY && from.y <= box.maxY
                && from.z >= box.minZ && from.z <= box.maxZ;
        if (inside) {
            double left = from.x - box.minX, right = box.maxX - from.x;
            double down = from.y - box.minY, up = box.maxY - from.y;
            double north = from.z - box.minZ, south = box.maxZ - from.z;
            double nearest = Math.min(Math.min(Math.min(left, right), Math.min(down, up)), Math.min(north, south));
            if (nearest == left) return new Vec3(box.minX - 0.08D, from.y, from.z);
            if (nearest == right) return new Vec3(box.maxX + 0.08D, from.y, from.z);
            if (nearest == down) return new Vec3(from.x, box.minY - 0.08D, from.z);
            if (nearest == up) return new Vec3(from.x, box.maxY + 0.08D, from.z);
            if (nearest == north) return new Vec3(from.x, from.y, box.minZ - 0.08D);
            return new Vec3(from.x, from.y, box.maxZ + 0.08D);
        }
        return new Vec3(Mth.clamp(from.x, box.minX, box.maxX),
                Mth.clamp(from.y, box.minY, box.maxY), Mth.clamp(from.z, box.minZ, box.maxZ));
    }

    public double distanceToNearestTargetablePartSqr(Vec3 from) {
        BinahPart part = getNearestTargetablePart(from);
        return part != null ? part.getBoundingBox().distanceToSqr(from) : from.distanceToSqr(getHeadPosition());
    }

    /** Resolves parent-targeted melee/AoE hits onto the nearest exposed model part. */
    public boolean hurtNearestExposedPart(AABB attackArea, DamageSource source, float amount, Vec3 attackerPosition) {
        if (level().isClientSide || !isAlive() || amount <= 0.0F
                || getAction() == ACTION_BURROW || getAction() == ACTION_EMERGE && getActionTicks() < 18) return false;
        int bestIndex = -1;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int i = 0; i < parts.length; i++) {
            if (!isPartPickable(i)) continue;
            AABB box = parts[i].getBoundingBox();
            if (!box.intersects(attackArea)) continue;
            double distance = box.distanceToSqr(attackerPosition);
            if (distance < bestDistance) {
                bestDistance = distance;
                bestIndex = i;
            }
        }
        return bestIndex >= 0 && hurtPart(bestIndex, source, amount);
    }

    public boolean hurtPart(int index, DamageSource source, float amount) {
        if (level().isClientSide || !isAlive() || amount <= 0.0F || index < 0 || index >= BinahHitboxLayout.SPECS.length) return false;
        if (getAction() == ACTION_BURROW || getAction() == ACTION_EMERGE && getActionTicks() < 18) return false;
        if (!isPartPickable(index)) return false;

        // A real strike against an exposed part is enough to provoke retaliation, even if
        // phase-lock, armor rounding, or temporary damage immunity prevents HP loss this tick.
        rememberAggressor(source);

        BinahHitboxLayout.Spec spec = BinahHitboxLayout.SPECS[index];
        float multiplier;
        if (spec.weakPoint()) {
            multiplier = 1.85F;
        } else if (spec.plateIndex() >= 0) {
            multiplier = 0.42F;
        } else {
            multiplier = 0.82F;
        }

        if (getAction() == ACTION_STUN) multiplier *= 1.75F;
        float applied = Math.max(0.1F, amount * multiplier);

        // Clamp the amount sent into LivingEntity.hurt BEFORE damage is applied. This prevents
        // lethal overkill from invoking die() before the phase lock can restore the threshold.
        // The lock remains active through the intermediate transformation and is released only
        // when the final form (phase 2) has fully emerged.
        if (getPhase() < 2) {
            float available = getHealth() - PHASE_TRANSITION_HEALTH;
            if (available <= 0.0F) return false;
            applied = Math.min(applied, available);
            if (applied <= 0.0F) return false;
        }

        float healthBefore = getHealth();
        boolean damaged = super.hurt(source, applied);
        float actualHealthDamage = damaged ? Math.max(0.0F, healthBefore - getHealth()) : 0.0F;
        if (damaged) {
            // Close the final sub-point gap created by armor rounding so the transition is exact.
            if (getPhase() < 2 && getHealth() > PHASE_TRANSITION_HEALTH
                    && getHealth() - PHASE_TRANSITION_HEALTH <= 1.0F) {
                setHealth(PHASE_TRANSITION_HEALTH);
                actualHealthDamage = Math.max(actualHealthDamage, healthBefore - PHASE_TRANSITION_HEALTH);
            }
            if (spec.plateIndex() >= 0) {
                int plate = spec.plateIndex();
                plateDamage[plate] += amount;
                if (plateDamage[plate] >= PLATE_DURABILITY) setPlateBroken(plate);
            }
            accumulateGroggy(actualHealthDamage);
            updatePhase();
        }
        return damaged;
    }


    /**
     * OP-only direct damage entry point. It deliberately bypasses model hitbox selection,
     * armor and plate multipliers, but retains the 50% phase gate and the ordinary groggy
     * threshold. The command therefore deals the exact amount shown in its feedback.
     */
    public float damageFromOperator(float requestedAmount) {
        if (level().isClientSide || !isAlive() || !Float.isFinite(requestedAmount) || requestedAmount <= 0.0F) {
            return 0.0F;
        }

        // Resolve a pending half-health transition before calculating the allowed damage.
        if (getPhase() == 0 && getHealth() <= PHASE_TRANSITION_HEALTH + 1.0F) {
            updatePhase();
        }

        float minimumHealth = getPhase() < 2 ? PHASE_TRANSITION_HEALTH : 0.0F;
        float before = getHealth();
        float actualDamage = Math.min(requestedAmount, Math.max(0.0F, before - minimumHealth));
        if (actualDamage <= 0.0F) return 0.0F;

        float remaining = Math.max(minimumHealth, before - actualDamage);
        setHealth(remaining);
        accumulateGroggy(actualDamage);

        if (getPhase() == 0 && getHealth() <= PHASE_TRANSITION_HEALTH + 1.0F) {
            updatePhase();
        }
        if (remaining <= 0.0F) {
            // Keep normal LivingEntity death, loot and boss-bar cleanup flow.
            die(damageSources().generic());
        }
        return actualDamage;
    }

    private void accumulateGroggy(float actualHealthDamage) {
        if (getAction() == ACTION_STUN || getAction() == ACTION_BURROW || getAction() == ACTION_EMERGE
                || actualHealthDamage <= 0.0F) return;
        // 1000 HUD units = 100%. Exactly 3,500 actual HP damage fills the groggy gauge.
        int gained = Math.max(1, Math.round(actualHealthDamage * GROGGY_FULL / GROGGY_REQUIRED_DAMAGE));
        int groggy = Math.min(GROGGY_FULL, entityData.get(DATA_GROGGY) + gained);
        entityData.set(DATA_GROGGY, groggy);
        if (groggy >= GROGGY_FULL) {
            startAction(ACTION_STUN);
            playBossSound(SoundEvents.WARDEN_ROAR, 2.4F, 0.48F);
        }
    }

    public boolean isPlateBroken(int plateIndex) {
        if (plateIndex < 0 || plateIndex >= 48) return false;
        if (plateIndex < 32) return (entityData.get(DATA_BROKEN_LOW) & (1 << plateIndex)) != 0;
        return (entityData.get(DATA_BROKEN_HIGH) & (1 << (plateIndex - 32))) != 0;
    }

    private void setPlateBroken(int plateIndex) {
        if (plateIndex < 32) {
            entityData.set(DATA_BROKEN_LOW, entityData.get(DATA_BROKEN_LOW) | (1 << plateIndex));
        } else {
            entityData.set(DATA_BROKEN_HIGH, entityData.get(DATA_BROKEN_HIGH) | (1 << (plateIndex - 32)));
        }
    }

    public int getAction() {
        return entityData.get(DATA_ACTION);
    }

    public int getActionTicks() {
        return entityData.get(DATA_ACTION_TICKS);
    }

    public int getPhase() {
        return entityData.get(DATA_PHASE);
    }

    public boolean isExposed() {
        return getAction() != ACTION_BURROW;
    }

    public int getGroggy() {
        return entityData.get(DATA_GROGGY);
    }

    public Vec3 getHeadPositionForRender() { return getHeadPosition(); }

    public Vec3 getBeamOriginForRender() {
        CompoundTag data = entityData.get(DATA_BEAM);
        return new Vec3(data.getDouble("ox"), data.getDouble("oy"), data.getDouble("oz"));
    }

    public Vec3 getBeamDirectionForRender() {
        CompoundTag data = entityData.get(DATA_BEAM);
        Vec3 direction = new Vec3(data.getDouble("dx"), data.getDouble("dy"), data.getDouble("dz"));
        return direction.lengthSqr() < 1.0E-6D ? getLookAngle() : direction.normalize();
    }

    public int getMissileTargetCountForRender() {
        return Mth.clamp(entityData.get(DATA_MISSILE_TARGETS).getInt("count"), 0, 4);
    }

    public Vec3 getMissileTargetForRender(int index) {
        if (index < 0 || index >= getMissileTargetCountForRender()) return position();
        CompoundTag data = entityData.get(DATA_MISSILE_TARGETS);
        return new Vec3(data.getDouble("x" + index), data.getDouble("y" + index), data.getDouble("z" + index));
    }

    public Vec3 getMissilePositionForRender(int index, float partialTick) {
        Vec3 start = getHeadPosition().add(0.0D, 2.0D, 0.0D);
        Vec3 end = getMissileTargetForRender(index);
        double progress = Mth.clamp((getActionTicks() + partialTick) / 34.0D, 0.0D, 1.0D);
        return start.lerp(end, progress).add(0.0D, Math.sin(progress * Math.PI) * 16.0D, 0.0D);
    }

    public int getSandstormTargetCountForRender() {
        return Mth.clamp(entityData.get(DATA_SANDSTORM_TARGETS).getInt("count"), 0, 8);
    }

    public Vec3 getSandstormTargetForRender(int index) {
        if (index < 0 || index >= getSandstormTargetCountForRender()) return position();
        CompoundTag data = entityData.get(DATA_SANDSTORM_TARGETS);
        return new Vec3(data.getDouble("x" + index), data.getDouble("y" + index), data.getDouble("z" + index));
    }

    private void syncBeamData() {
        CompoundTag data = new CompoundTag();
        data.putDouble("ox", laserOrigin.x); data.putDouble("oy", laserOrigin.y); data.putDouble("oz", laserOrigin.z);
        data.putDouble("dx", laserDirection.x); data.putDouble("dy", laserDirection.y); data.putDouble("dz", laserDirection.z);
        entityData.set(DATA_BEAM, data);
    }

    private void syncMissileTargets() {
        CompoundTag data = new CompoundTag();
        data.putInt("count", Math.min(4, missileTargets.size()));
        for (int i = 0; i < Math.min(4, missileTargets.size()); i++) {
            Vec3 p = missileTargets.get(i).position;
            data.putDouble("x" + i, p.x); data.putDouble("y" + i, p.y); data.putDouble("z" + i, p.z);
        }
        entityData.set(DATA_MISSILE_TARGETS, data);
    }

    /** Same synchronized major-joint rotation applied by the client model, in degrees. */
    public float getSectionAnimationRollForClient(int section) {
        return getSectionAnimationRoll(section);
    }

    /** Extra model-space Y offset, in original Bedrock pixels, for each animated major body section. */
    public float getSectionYOffsetPixels(int section) {
        int delay;
        int duration = 72;
        switch (section) {
            case 3 -> delay = 0;   // head breaches first
            case 2 -> delay = 18;  // front body
            case 1 -> delay = 38;  // middle body
            case 0 -> delay = 58;  // tail-side body last
            default -> { return 0.0F; }
        }

        int currentAction = getAction();
        if (currentAction == ACTION_EMERGE) {
            float progress = Mth.clamp((getActionTicks() - delay) / (float) duration, 0.0F, 1.0F);
            progress = progress * progress * (3.0F - 2.0F * progress);
            return -320.0F * (1.0F - progress);
        }
        if (currentAction == ACTION_BURROW) {
            int burrowDelay = switch (section) {
                case 3 -> 0;   // head dives first
                case 2 -> 7;
                case 1 -> 14;
                case 0 -> 21;  // tail disappears last
                default -> 0;
            };
            float progress = Mth.clamp((getActionTicks() - burrowDelay) / 28.0F, 0.0F, 1.0F);
            progress = progress * progress * (3.0F - 2.0F * progress);
            return -320.0F * progress;
        }
        return 0.0F;
    }

    /** Original animation track angle used by the server-side part transforms. */
    private float getSectionAnimationRoll(int section) {
        int currentAction = getAction();
        int ticks = getActionTicks();
        if (section == 0) return 0.0F;
        if (section == 1 || section == 2) {
            if (currentAction == ACTION_EMERGE) return (section == 1 ? -8.0F : 10.0F) * Mth.sin((ticks - (section == 1 ? 0 : 10)) * 0.055F);
            if (currentAction == ACTION_BURROW) return (section == 1 ? 8.0F : -10.0F) * Mth.sin(ticks * 0.08F);
            if (currentAction == ACTION_STUN) return 7.0F * Mth.sin(ticks * 0.18F + section);
            // Original idle anim rotates these two joints through 360 degrees in 2.8333 seconds.
            float animationTicks = 2.8333F * 20.0F;
            return 360.0F * ((tickCount % animationTicks) / animationTicks);
        }
        if (section == 3) {
            if (currentAction == ACTION_EMERGE) return 8.0F * Mth.sin(ticks * 0.12F);
            if (currentAction == ACTION_BURROW) return 16.0F + 6.0F * Mth.sin(ticks * 0.18F);
            if (currentAction == ACTION_ROAR) return 72.5F - 4.0F * Mth.sin(ticks * 0.35F);
            if (currentAction == ACTION_LASER_CHARGE) return -12.0F * Mth.sin(Math.min(1.0F, ticks / 35.0F) * Mth.PI);
            if (currentAction == ACTION_LASER_FIRE) return 72.5F;
            if (currentAction == ACTION_SUPER_BEAM_CHARGE) return 72.0F * Mth.clamp(ticks / (float) SUPER_BEAM_CHARGE_TICKS, 0.0F, 1.0F);
            if (currentAction == ACTION_SUPER_BEAM) return 78.0F + 1.8F * Mth.sin(ticks * 0.11F);
            if (currentAction == ACTION_MISSILE_LOCK || currentAction == ACTION_MISSILE_TRAVEL) return 7.0F * Mth.sin(tickCount * 0.12F);
            if (currentAction == ACTION_STUN) return -18.0F + 4.0F * Mth.sin(ticks * 0.13F);
            // Original head idle track rises to +5 degrees and returns over 2.8333 seconds.
            float t = tickCount % (2.8333F * 20.0F);
            float split = 1.4583F * 20.0F;
            return t <= split ? 5.0F * t / split : 5.0F * (1.0F - (t - split) / (2.8333F * 20.0F - split));
        }
        return 0.0F;
    }

    public float getWeakPointAnimationRollForClient() {
        return getWeakPointAnimationRoll();
    }

    private float getWeakPointAnimationRoll() {
        if (getAction() == ACTION_STUN) return 6.0F * Mth.sin(getActionTicks() * 0.12F);
        if (getAction() != ACTION_IDLE) return 0.0F;
        float time = tickCount % (2.8333F * 20.0F);
        float start = 1.3333F * 20.0F;
        float end = 2.75F * 20.0F;
        if (time <= start) return -5.0F * time / start;
        if (time >= end) return 0.0F;
        return -5.0F * (1.0F - (time - start) / (end - start));
    }

    private Vec3 modelToWorld(double localX, double localY, double localZ, int section, boolean addSectionYOffset) {
        double x = localX;
        double y = localY + ROOT_MODEL_OFFSET_PIXELS
                + (section == 3 ? -HEAD_NECK_DROP_PIXELS : 0.0D)
                + (addSectionYOffset ? getSectionYOffsetPixels(section) : 0.0D);
        double z = localZ;

        // The original geo is authored along +X. GeoEntityRenderer applies 180°-entityYaw;
        // the BinahModel adds +90°, giving the exact forward vector for the head.
        double yaw = Math.toRadians(270.0D - getYRot());
        double c = Math.cos(yaw);
        double s = Math.sin(yaw);
        double worldX = getX() + ((c * x + s * z) / 16.0D) * MODEL_SCALE;
        double worldZ = getZ() + ((-s * x + c * z) / 16.0D) * MODEL_SCALE;
        double worldY = getY() + (y / 16.0D) * MODEL_SCALE;
        return new Vec3(worldX, worldY, worldZ);
    }

    private void updateMultipartBounds() {
        float yawRollBySection[] = new float[4];
        for (int section = 0; section < 4; section++) yawRollBySection[section] = getSectionAnimationRoll(section);

        for (int i = 0; i < parts.length; i++) {
            BinahHitboxLayout.Spec spec = BinahHitboxLayout.SPECS[i];
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            double angle = Math.toRadians(yawRollBySection[spec.section()]);
            double ca = Math.cos(angle), sa = Math.sin(angle);
            for (int cx = 0; cx < 2; cx++) {
                for (int cy = 0; cy < 2; cy++) {
                    for (int cz = 0; cz < 2; cz++) {
                        double x = cx == 0 ? spec.minX() : spec.maxX();
                        double y = cy == 0 ? spec.minY() : spec.maxY();
                        double z = cz == 0 ? spec.minZ() : spec.maxZ();
                        if ("bone63".equals(spec.bone())) {
                            double childAngle = Math.toRadians(getWeakPointAnimationRoll());
                            double childCos = Math.cos(childAngle), childSin = Math.sin(childAngle);
                            double childPivotX = 214.6288D, childPivotY = 282.0686D;
                            double childDx = x - childPivotX, childDy = y - childPivotY;
                            x = childPivotX + childDx * childCos - childDy * childSin;
                            y = childPivotY + childDx * childSin + childDy * childCos;
                        }
                        if (spec.section() == 1 || spec.section() == 2 || spec.section() == 3) {
                            double px = spec.pivotX();
                            double py = spec.pivotY();
                            double dx = x - px;
                            double dy = y - py;
                            x = px + dx * ca - dy * sa;
                            y = py + dx * sa + dy * ca;
                        }
                        Vec3 world = modelToWorld(x, y, z, spec.section(), true);
                        minX = Math.min(minX, world.x);
                        minY = Math.min(minY, world.y);
                        minZ = Math.min(minZ, world.z);
                        maxX = Math.max(maxX, world.x);
                        maxY = Math.max(maxY, world.y);
                        maxZ = Math.max(maxZ, world.z);
                    }
                }
            }

            // Anything below the terrain surface is not targetable. The exposed face remains a real hit volume.
            minY = Math.max(minY, getY() + PART_GROUND_CLIP);
            if (maxY < minY) maxY = minY;
            AABB box = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
            BinahPart part = parts[i];
            part.setPos((minX + maxX) * 0.5D, (minY + maxY) * 0.5D, (minZ + maxZ) * 0.5D);
            part.setBoundingBox(box);
        }
    }

    private Vec3 getHeadPosition() {
        // bone63 is the front facial assembly and the weak point hitbox.
        BinahHitboxLayout.Spec head = BinahHitboxLayout.SPECS[48 + 2];
        double x = (head.minX() + head.maxX()) * 0.5D;
        double y = (head.minY() + head.maxY()) * 0.5D;
        double z = (head.minZ() + head.maxZ()) * 0.5D;
        double childAngle = Math.toRadians(getWeakPointAnimationRoll());
        double childCos = Math.cos(childAngle), childSin = Math.sin(childAngle);
        double dx = x - 214.6288D, dy = y - 282.0686D;
        x = 214.6288D + dx * childCos - dy * childSin;
        y = 282.0686D + dx * childSin + dy * childCos;
        double parentAngle = Math.toRadians(getSectionAnimationRoll(3));
        double px = x, py = y;
        x = px * Math.cos(parentAngle) - py * Math.sin(parentAngle);
        y = px * Math.sin(parentAngle) + py * Math.cos(parentAngle);
        return modelToWorld(x, y, z, 3, true);
    }

    @Override
    public void tick() {
        double anchorX = getX(), anchorY = getY(), anchorZ = getZ();
        super.tick();
        setNoGravity(true);
        setPos(anchorX, anchorY, anchorZ);
        setDeltaMovement(Vec3.ZERO);
        fallDistance = 0.0F;
        updateMultipartBounds();

        if (level().isClientSide) return;
        if (!initialSequenceStarted) {
            initialSequenceStarted = true;
            startAction(ACTION_EMERGE);
            attackCooldown = 90;
        }

        updateBossbar();
        updatePhase();
        tickBossAI();
        // AI may change the boss yaw, animation tick, or action this frame. Rebuild the
        // authoritative hit volumes after those changes so gameplay never lags the mesh.
        updateMultipartBounds();
    }

    private void updateBossbar() {
        if (!(level() instanceof ServerLevel server) || tickCount % 10 != 0) return;
        bossEvent.setProgress(Mth.clamp(getHealth() / getMaxHealth(), 0.0F, 1.0F));
        BossEvent.BossBarColor color = switch (getPhase()) {
            case 1 -> BossEvent.BossBarColor.RED;
            case 2 -> BossEvent.BossBarColor.YELLOW;
            default -> BossEvent.BossBarColor.PURPLE;
        };
        bossEvent.setColor(color);
        bossEvent.setName(Component.translatable("boss.alicemod.binah.title", phaseName(), actionName(), getGroggy() / 10));

        AABB range = new AABB(getX() - BOSSBAR_RANGE, getY() - 48, getZ() - BOSSBAR_RANGE,
                getX() + BOSSBAR_RANGE, getY() + 64, getZ() + BOSSBAR_RANGE);
        List<ServerPlayer> nearby = server.getEntitiesOfClass(ServerPlayer.class, range,
                player -> player.isAlive() && !player.isSpectator()
                        && player.distanceToSqr(this) <= BOSSBAR_RANGE * BOSSBAR_RANGE);
        Set<UUID> nearbyIds = new HashSet<>();
        for (ServerPlayer player : nearby) {
            nearbyIds.add(player.getUUID());
            bossEvent.addPlayer(player);
        }
        for (ServerPlayer tracked : new ArrayList<>(bossEvent.getPlayers())) {
            if (!nearbyIds.contains(tracked.getUUID())) bossEvent.removePlayer(tracked);
        }
    }

    private Component phaseName() {
        return Component.translatable(phaseTranslationKey());
    }

    private String phaseTranslationKey() {
        return "boss.alicemod.binah.phase." + (getPhase() + 1);
    }

    private Component actionName() {
        String key = switch (getAction()) {
            case ACTION_EMERGE -> "emerge";
            case ACTION_BURROW -> "burrow";
            case ACTION_ROAR -> "roar";
            case ACTION_LASER_CHARGE -> "laser_charge";
            case ACTION_LASER_FIRE -> "laser";
            case ACTION_SUPER_BEAM_CHARGE -> "super_beam_charge";
            case ACTION_SUPER_BEAM -> "super_beam";
            case ACTION_MISSILE_LOCK, ACTION_MISSILE_TRAVEL -> "missile";
            case ACTION_SANDSTORM -> "sandstorm";
            case ACTION_STUN -> "groggy";
            default -> "idle";
        };
        return Component.translatable(actionTranslationKey(key));
    }

    private String actionTranslationKey(String actionKey) {
        return "boss.alicemod.binah.action." + actionKey;
    }

    private void updatePhase() {
        // The first form stops at exactly half health. Phase 1 is the transformation window;
        // the final form unlocks the remaining half only after its emerge animation completes.
        if (getPhase() == 0 && getHealth() <= PHASE_TRANSITION_HEALTH + 1.0F) {
            setHealth(PHASE_TRANSITION_HEALTH);
            phase = 1;
            attackSequenceIndex = 0;
            entityData.set(DATA_PHASE, phase);
            phaseTransitionQueued = true;
        }
    }

    private void completeFinalFormTransition() {
        phase = 2;
        entityData.set(DATA_PHASE, 2);
        setHealth(BINAH_MAX_HEALTH);
        entityData.set(DATA_GROGGY, 0);
        attackSequenceIndex = 0;
        phaseTransitionQueued = false;
    }

    private void tickBossAI() {
        if (getAction() == ACTION_STUN) {
            int ticks = getActionTicks() + 1;
            entityData.set(DATA_ACTION_TICKS, ticks);
            if (ticks >= 180) {
                entityData.set(DATA_GROGGY, 0);
                finishAttack(78);
            }
            return;
        }
        if (phaseTransitionQueued && getAction() != ACTION_BURROW && getAction() != ACTION_EMERGE) {
            phaseTransitionQueued = false;
            startAction(ACTION_BURROW);
            playBossSound(SoundEvents.ENDER_DRAGON_GROWL, 2.0F, 0.68F);
            return;
        }

        if (getAction() == ACTION_BURROW) {
            int ticks = getActionTicks() + 1;
            entityData.set(DATA_ACTION_TICKS, ticks);
            if (ticks >= 52) {
                startAction(ACTION_EMERGE);
                attackCooldown = 60;
            }
            return;
        }
        if (getAction() == ACTION_EMERGE) {
            int ticks = getActionTicks() + 1;
            entityData.set(DATA_ACTION_TICKS, ticks);
            if (ticks >= 132) {
                if (getPhase() == 1) {
                    // Transformation is complete: refill all 35,000 HP only after the final form appears.
                    completeFinalFormTransition();
                }
                startAction(ACTION_ROAR);
                attackCooldown = 64;
            } else {
            }
            return;
        }

        expireProvokedTargets();
        LivingEntity target = findNearestCombatTarget(160.0D);
        if (target != null) faceTarget(target);
        tickActionState(target);
    }

    /**
     * Players are normal raid targets. Non-player entities become targets only after they
     * actually damage Binah; this avoids making her indiscriminately attack every passive mob.
     */
    @Nullable
    private LivingEntity findNearestCombatTarget(double range) {
        AABB area = new AABB(getX() - range, getY() - range * 0.5D, getZ() - range,
                getX() + range, getY() + range * 0.75D, getZ() + range);
        List<LivingEntity> candidates = level().getEntitiesOfClass(LivingEntity.class, area,
                entity -> isCombatTarget(entity) && entity.distanceToSqr(this) <= range * range);

        // Immediately retaliate against the most recent hostile non-player aggressor.
        LivingEntity recentAggressor = candidates.stream()
                .filter(entity -> !(entity instanceof Player) && isProvokedAggressor(entity))
                .max(Comparator.comparingInt(entity -> provokedTargets.getOrDefault(entity.getUUID(), Integer.MIN_VALUE)))
                .orElse(null);
        if (recentAggressor != null) return recentAggressor;

        return candidates.stream().filter(Player.class::isInstance)
                .min(Comparator.comparingDouble(this::distanceToSqr)).orElse(null);
    }

    private boolean isCombatTarget(LivingEntity entity) {
        if (entity == null || entity == this || !entity.isAlive() || entity.isSpectator()
                || entity instanceof BinahEntity || entity.isAlliedTo(this) || isAlliedTo(entity)) return false;
        if (entity instanceof Player player) return !player.isCreative();
        return isProvokedAggressor(entity);
    }

    private boolean isProvokedAggressor(LivingEntity entity) {
        if (provokedTargets.getOrDefault(entity.getUUID(), Integer.MIN_VALUE) > tickCount) return true;
        return entity instanceof Mob mob && mob.getTarget() == this;
    }

    private void rememberAggressor(DamageSource source) {
        Entity attacker = source == null ? null : source.getEntity();
        if (!(attacker instanceof LivingEntity) && source != null
                && source.getDirectEntity() instanceof Projectile projectile) {
            attacker = projectile.getOwner();
        }
        if (!(attacker instanceof LivingEntity living) || living == this || !living.isAlive()
                || living instanceof BinahEntity || living.isSpectator()
                || living instanceof Player player && player.isCreative()
                || living.isAlliedTo(this) || isAlliedTo(living)) return;
        provokedTargets.put(living.getUUID(), tickCount + AGGRESSOR_MEMORY_TICKS);
    }

    private void expireProvokedTargets() {
        provokedTargets.entrySet().removeIf(entry -> entry.getValue() <= tickCount);
    }

    private List<LivingEntity> getCombatants(AABB area) {
        return level().getEntitiesOfClass(LivingEntity.class, area, this::isCombatTarget);
    }

    private void faceTarget(LivingEntity target) {
        Vec3 head = getHeadPosition();
        Vec3 delta = target.getEyePosition().subtract(head);
        float desiredYaw = (float) (Mth.atan2(delta.z, delta.x) * (180.0D / Math.PI)) - 90.0F;
        float desiredPitch = (float) (-Mth.atan2(delta.y, Math.sqrt(delta.x * delta.x + delta.z * delta.z)) * (180.0D / Math.PI));
        setYRot(Mth.approachDegrees(getYRot(), desiredYaw, 1.25F));
        setYHeadRot(getYRot());
        setYBodyRot(getYRot());
        setXRot(Mth.approachDegrees(getXRot(), Mth.clamp(desiredPitch, -22.0F, 22.0F), 0.65F));
    }

    private void tickActionState(@Nullable LivingEntity target) {
        int current = getAction();
        int ticks = getActionTicks() + 1;
        entityData.set(DATA_ACTION_TICKS, ticks);

        switch (current) {
            case ACTION_ROAR -> {
                if (ticks == 22) doRoarPulse();
                if (ticks >= 48) finishAttack(90);
            }
            case ACTION_LASER_CHARGE -> {
                // Keep the warning line aligned with the moving head while it tracks the target.
                laserOrigin = getHeadPosition();
                if (target != null) {
                    Vec3 aimed = target.getEyePosition().subtract(laserOrigin);
                    if (aimed.lengthSqr() > 1.0E-6D) laserDirection = aimed.normalize();
                }
                syncBeamData();
                if (ticks >= 40) {
                    laserHitTargets.clear();
                    startAction(ACTION_LASER_FIRE);
                    // Capture the mouth position after the head's attack pose is applied, so
                    // the visible muzzle, server beam, and hit path start at the same point.
                    laserOrigin = getHeadPosition();
                    Vec3 aimed = target == null ? getLookAngle() : target.getEyePosition().subtract(laserOrigin);
                    laserDirection = aimed.lengthSqr() > 1.0E-6D ? aimed.normalize() : getLookAngle();
                    syncBeamData();
                    playBossSound(SoundEvents.GHAST_SHOOT, 2.4F, 0.62F);
                }
            }
            case ACTION_LASER_FIRE -> {
                emitAndApplyLaser(ticks);
                if (ticks >= 26) finishAttack(65);
            }
            case ACTION_SUPER_BEAM_CHARGE -> {
                updateSuperBeamAim(target, 0.12D);
                if (ticks % 10 == 0) playBossSound(SoundEvents.BEACON_POWER_SELECT, 2.1F, 0.45F + ticks * 0.002F);
                if (ticks >= SUPER_BEAM_CHARGE_TICKS) {
                    startAction(ACTION_SUPER_BEAM);
                    updateSuperBeamAim(target, 0.0D);
                    superBeamTargetCooldowns.clear();
                    playBossSound(SoundEvents.GHAST_SHOOT, 5.0F, 0.30F);
                }
            }
            case ACTION_SUPER_BEAM -> {
                // A slow, deliberate tracking sweep gives the enormous beam time to carve its path.
                updateSuperBeamAim(target, 0.028D);
                carveSuperBeamSlice(ticks);
                applySuperBeamDamage(ticks);
                if (ticks % 40 == 0) playBossSound(SoundEvents.LIGHTNING_BOLT_THUNDER, 1.45F, 0.42F + (ticks % 80) * 0.001F);
                if (ticks >= SUPER_BEAM_DURATION_TICKS) {
                    superBeamTargetCooldowns.clear();
                    finishAttack(180);
                }
            }
            case ACTION_MISSILE_LOCK -> {
                updateMissileTargets();
                if (ticks >= 46) {
                    startAction(ACTION_MISSILE_TRAVEL);
                    missileImpactApplied = false;
                    playBossSound(SoundEvents.BLAZE_SHOOT, 2.0F, 0.78F);
                }
            }
            case ACTION_MISSILE_TRAVEL -> {
                updateMissileTargets();
                if (ticks >= 34 && !missileImpactApplied) {
                    applyMissileImpacts();
                    missileImpactApplied = true;
                }
                if (ticks >= 40) finishAttack(72);
            }
            case ACTION_SANDSTORM -> {
                if (ticks % 4 == 0) syncSandstormTargets();
                if (ticks >= 34 && ticks <= 126 && (ticks - 34) % 23 == 0) applySandstormPulse(ticks);
                if (ticks >= 142) finishAttack(100);
            }
            default -> {
                if (attackCooldown > 0) attackCooldown--;
                if (target != null && attackCooldown <= 0) startNextPatternAttack();
            }
        }
    }

    private void startNextPatternAttack() {
        int[] pattern = ATTACK_PATTERNS[getPhase()];
        if (attackSequenceIndex >= pattern.length) attackSequenceIndex = 0;
        int type = pattern[attackSequenceIndex++];
        if (type == 1) {
            startAction(ACTION_LASER_CHARGE);
            laserOrigin = getHeadPosition();
            LivingEntity target = findNearestCombatTarget(160.0D);
            laserDirection = target == null ? getLookAngle() : target.getEyePosition().subtract(laserOrigin).normalize();
            laserHitTargets.clear();
            playBossSound(SoundEvents.ENDER_DRAGON_GROWL, 1.5F, 0.92F);
        } else if (type == 2) {
            prepareMissileTargets();
            if (missileTargets.isEmpty()) {
                finishAttack(30);
                return;
            }
            startAction(ACTION_MISSILE_LOCK);
        } else if (type == 3) {
            startAction(ACTION_SANDSTORM);
            playBossSound(SoundEvents.WITHER_SPAWN, 1.8F, 0.76F);
        } else if (type == 4) {
            startAction(ACTION_ROAR);
            playBossSound(SoundEvents.WARDEN_ROAR, 2.2F, 0.62F);
        } else {
            startAction(ACTION_SUPER_BEAM_CHARGE);
            LivingEntity target = findNearestCombatTarget(220.0D);
            laserDirection = target == null ? getLookAngle().normalize()
                    : target.getEyePosition().subtract(getHeadPosition()).normalize();
            if (laserDirection.lengthSqr() < 1.0E-6D) laserDirection = getLookAngle().normalize();
            laserOrigin = getHeadPosition().add(laserDirection.scale(3.35D));
            syncBeamData();
            superBeamTargetCooldowns.clear();
            playBossSound(SoundEvents.ENDER_DRAGON_GROWL, 3.2F, 0.34F);
        }
    }

    private void startAction(int nextAction) {
        entityData.set(DATA_ACTION, nextAction);
        entityData.set(DATA_ACTION_TICKS, 0);
        if (nextAction == ACTION_LASER_FIRE) laserHitTargets.clear();
        if (nextAction == ACTION_MISSILE_TRAVEL) missileImpactApplied = false;
        if (nextAction == ACTION_MISSILE_LOCK) syncMissileTargets();
        if (nextAction == ACTION_SANDSTORM) syncSandstormTargets();
        if (nextAction != ACTION_SUPER_BEAM) superBeamTargetCooldowns.clear();
    }

    private void finishAttack(int cooldown) {
        startAction(ACTION_IDLE);
        attackCooldown = cooldown;
    }

    /**
     * Moves the synchronized beam origin to the front of Binah's facial assembly (the mouth)
     * and smoothly follows the current target while preserving a stable direction between targets.
     */
    private void updateSuperBeamAim(@Nullable LivingEntity target, double turnAmount) {
        if (laserDirection.lengthSqr() < 1.0E-6D) laserDirection = getLookAngle().normalize();
        Vec3 direction = laserDirection.normalize();
        Vec3 mouth = getHeadPosition().add(direction.scale(3.35D));
        if (target != null && turnAmount > 0.0D) {
            Vec3 desired = target.getEyePosition().subtract(mouth);
            if (desired.lengthSqr() > 1.0E-6D) {
                Vec3 blended = direction.lerp(desired.normalize(), Mth.clamp((float) turnAmount, 0.0F, 1.0F));
                if (blended.lengthSqr() > 1.0E-6D) direction = blended.normalize();
            }
        }
        laserDirection = direction;
        laserOrigin = getHeadPosition().add(direction.scale(3.35D));
        syncBeamData();
    }

    /**
     * The destructive front advances along the visible beam over the ten-second firing window.
     * A thin, overlapping slice is removed each tick so the server never processes the entire
     * 220-block corridor in one frame. Mob-griefing rules and loaded chunks are always respected.
     */
    private void carveSuperBeamSlice(int ticks) {
        if (!(level() instanceof ServerLevel) || !ForgeEventFactory.getMobGriefingEvent(level(), this)) return;
        Vec3 direction = laserDirection.normalize();
        double progress = Mth.clamp(ticks / (double) SUPER_BEAM_DURATION_TICKS, 0.0D, 1.0D);
        double front = SUPER_BEAM_RANGE * progress;
        double sliceCenter = Math.max(0.0D, front - 0.55D);
        double radius = 6.5D + progress * 0.75D;
        Vec3 center = laserOrigin.add(direction.scale(sliceCenter));
        int extent = (int) Math.ceil(radius + 1.0D);
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
        int destroyed = 0;

        outer:
        for (int x = Mth.floor(center.x) - extent; x <= Mth.floor(center.x) + extent; x++) {
            for (int y = Mth.floor(center.y) - extent; y <= Mth.floor(center.y) + extent; y++) {
                for (int z = Mth.floor(center.z) - extent; z <= Mth.floor(center.z) + extent; z++) {
                    mutable.set(x, y, z);
                    if (!level().hasChunkAt(mutable)) continue;
                    Vec3 blockCenter = Vec3.atCenterOf(mutable);
                    Vec3 relative = blockCenter.subtract(laserOrigin);
                    double along = relative.dot(direction);
                    if (Math.abs(along - sliceCenter) > 0.78D) continue;
                    Vec3 closest = laserOrigin.add(direction.scale(along));
                    if (blockCenter.distanceToSqr(closest) > radius * radius) continue;

                    BlockState state = level().getBlockState(mutable);
                    if (state.isAir() || state.hasBlockEntity() || state.getDestroySpeed(level(), mutable) < 0.0F) continue;
                    if (level().destroyBlock(mutable, false, this)) {
                        destroyed++;
                        if (destroyed >= SUPER_BEAM_MAX_BLOCKS_PER_TICK) break outer;
                    }
                }
            }
        }
    }

    /** Continuous corridor damage, throttled per target, with a strong heat/burn component. */
    private void applySuperBeamDamage(int ticks) {
        Vec3 direction = laserDirection.normalize();
        // The energy column is already fully present along its full length; damage therefore
        // applies anywhere inside it for the entire ten-second firing window. Terrain is still
        // erased progressively by carveSuperBeamSlice so block work stays spread across ticks.
        double beamLength = SUPER_BEAM_RANGE;
        Vec3 beamEnd = laserOrigin.add(direction.scale(beamLength));
        AABB area = new AABB(laserOrigin, beamEnd).inflate(SUPER_BEAM_DAMAGE_RADIUS + 2.0D);
        superBeamTargetCooldowns.entrySet().removeIf(entry -> entry.getValue() <= tickCount);

        for (LivingEntity target : getCombatants(area)) {
            Vec3 center = target.position().add(0.0D, target.getBbHeight() * 0.5D, 0.0D);
            Vec3 relative = center.subtract(laserOrigin);
            double along = relative.dot(direction);
            if (along < -1.0D || along > beamLength + 1.5D) continue;
            Vec3 closest = laserOrigin.add(direction.scale(Math.max(0.0D, along)));
            double hitRadius = SUPER_BEAM_DAMAGE_RADIUS + target.getBbWidth() * 0.5D;
            if (center.distanceToSqr(closest) > hitRadius * hitRadius) continue;
            if (superBeamTargetCooldowns.getOrDefault(target.getUUID(), Integer.MIN_VALUE) > tickCount) continue;

            superBeamTargetCooldowns.put(target.getUUID(), tickCount + 10);
            if (SovereignDamageSystem.applyDamageWithSource(target, this, damageSources().mobAttack(this), 13.0F + getPhase() * 3.0F)) {
                target.setSecondsOnFire(8);
                Vec3 impulse = direction.scale(0.36D).add(0.0D, 0.10D, 0.0D);
                target.setDeltaMovement(target.getDeltaMovement().add(impulse));
                target.hurtMarked = true;
                provokeRetaliation(target);
            }
        }
    }

    private void prepareMissileTargets() {
        missileTargets.clear();
        AABB search = new AABB(getX() - MISSILE_TARGET_RANGE, getY() - 64, getZ() - MISSILE_TARGET_RANGE,
                getX() + MISSILE_TARGET_RANGE, getY() + 80, getZ() + MISSILE_TARGET_RANGE);
        List<LivingEntity> candidates = getCombatants(search).stream()
                .filter(entity -> entity.distanceToSqr(this) <= MISSILE_TARGET_RANGE * MISSILE_TARGET_RANGE)
                .sorted(Comparator.comparingDouble(this::distanceToSqr))
                .toList();
        int count = Math.min(4, candidates.size());
        for (int i = 0; i < count; i++) {
            LivingEntity target = candidates.get(i);
            Vec3 predicted = target.position().add(target.getDeltaMovement().scale(10.0D));
            missileTargets.add(new MissileTarget(target.getUUID(), predicted));
        }
        syncMissileTargets();
    }

    /** Retarget each missile during flight so it follows moving raid members and provoked mobs. */
    private void updateMissileTargets() {
        if (missileTargets.isEmpty()) return;
        AABB search = new AABB(getX() - 180, getY() - 90, getZ() - 180,
                getX() + 180, getY() + 110, getZ() + 180);
        Map<UUID, LivingEntity> current = new HashMap<>();
        // Keep following the original lock even after the short aggro timer expires during flight.
        for (LivingEntity entity : level().getEntitiesOfClass(LivingEntity.class, search,
                living -> living.isAlive() && living != this && !(living instanceof BinahEntity))) {
            current.put(entity.getUUID(), entity);
        }
        for (int i = 0; i < missileTargets.size(); i++) {
            MissileTarget previous = missileTargets.get(i);
            LivingEntity target = current.get(previous.target());
            if (target != null) {
                Vec3 predicted = target.position().add(target.getDeltaMovement().scale(5.0D));
                missileTargets.set(i, new MissileTarget(previous.target(), predicted));
            }
        }
        syncMissileTargets();
    }

    private void emitAndApplyLaser(int ticks) {
        if (level().isClientSide) return;
        Vec3 origin = laserOrigin;
        Vec3 direction = laserDirection.normalize();
        Vec3 requestedEnd = origin.add(direction.scale(LASER_RANGE));
        BlockHitResult blockHit = level().clip(new ClipContext(origin, requestedEnd,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        Vec3 end = blockHit.getType() == BlockHitResult.Type.MISS ? requestedEnd : blockHit.getLocation();
        if (ticks == 2) playBossSound(SoundEvents.GENERIC_EXPLODE, 3.0F, 0.52F);

        AABB search = new AABB(origin, end).inflate(2.1D);
        for (LivingEntity target : getCombatants(search)) {
            if (laserHitTargets.contains(target.getUUID())) continue;
            double radius = 1.45D + Math.min(0.55D, target.getBbWidth() * 0.12D);
            AABB beamHitVolume = target.getBoundingBox().inflate(radius, 1.10D, radius);
            Vec3 hitPoint = beamHitVolume.clip(origin, end).orElse(null);
            if (hitPoint != null && canSeeFrom(origin, hitPoint)) {
                if (SovereignDamageSystem.applyDamageWithSource(target, this, damageSources().mobAttack(this), 22.0F + getPhase() * 5.0F)) {
                    target.setSecondsOnFire(3);
                    laserHitTargets.add(target.getUUID());
                    provokeRetaliation(target);
                }
            }
        }
    }

    private boolean canSeeFrom(Vec3 start, Vec3 end) {
        BlockHitResult hit = level().clip(new ClipContext(start, end,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        return hit.getType() == BlockHitResult.Type.MISS || hit.getLocation().distanceTo(end) <= 0.12D;
    }

    private Vec3 closestPointOnSegment(Vec3 start, Vec3 end, Vec3 point) {
        Vec3 segment = end.subtract(start);
        double lengthSqr = segment.lengthSqr();
        if (lengthSqr < 1.0E-6D) return start;
        double t = Mth.clamp(point.subtract(start).dot(segment) / lengthSqr, 0.0D, 1.0D);
        return start.add(segment.scale(t));
    }

    private void applyMissileImpacts() {
        if (level().isClientSide) return;
        Set<UUID> impacted = new HashSet<>();
        for (MissileTarget missile : missileTargets) {
            Vec3 impact = missile.position();
            AABB blast = new AABB(impact.x - 4.8D, impact.y - 3.0D, impact.z - 4.8D,
                    impact.x + 4.8D, impact.y + 4.0D, impact.z + 4.8D);
            for (LivingEntity target : getCombatants(blast)) {
                if (!impacted.add(target.getUUID()) || target.distanceToSqr(impact) > 4.8D * 4.8D) continue;
                if (SovereignDamageSystem.applyDamageWithSource(target, this, damageSources().mobAttack(this), 15.0F + getPhase() * 2.5F)) {
                    Vec3 away = target.position().subtract(impact);
                    Vec3 horizontal = new Vec3(away.x, 0.0D, away.z);
                    if (horizontal.lengthSqr() < 1.0E-5D) horizontal = new Vec3(0.0D, 0.0D, 1.0D);
                    target.setDeltaMovement(target.getDeltaMovement().add(horizontal.normalize().scale(0.78D).add(0.0D, 0.16D, 0.0D)));
                    target.hurtMarked = true;
                    provokeRetaliation(target);
                }
            }
        }
        playBossSound(SoundEvents.GENERIC_EXPLODE, 2.4F, 0.75F);
    }

    private AABB getSandstormArea() {
        return new AABB(getX() - SANDSTORM_RADIUS, getY() - 48.0D, getZ() - SANDSTORM_RADIUS,
                getX() + SANDSTORM_RADIUS, getY() + 68.0D, getZ() + SANDSTORM_RADIUS);
    }

    /** Sync up to eight actual combat targets so the field wraps both players and provoked mobs. */
    private void syncSandstormTargets() {
        List<LivingEntity> targets = getCombatants(getSandstormArea()).stream()
                .filter(target -> target.distanceToSqr(this) <= SANDSTORM_RADIUS * SANDSTORM_RADIUS)
                .sorted(Comparator.comparingDouble(this::distanceToSqr))
                .limit(8)
                .toList();
        CompoundTag data = new CompoundTag();
        data.putInt("count", targets.size());
        for (int i = 0; i < targets.size(); i++) {
            Vec3 point = targets.get(i).position();
            data.putDouble("x" + i, point.x);
            data.putDouble("y" + i, point.y);
            data.putDouble("z" + i, point.z);
        }
        entityData.set(DATA_SANDSTORM_TARGETS, data);
    }

    private void applySandstormPulse(int ticks) {
        AABB area = getSandstormArea();
        float damage = ticks >= 103 ? 12.0F : 7.5F;
        for (LivingEntity target : getCombatants(area)) {
            if (target.distanceToSqr(this) > SANDSTORM_RADIUS * SANDSTORM_RADIUS) continue;
            if (SovereignDamageSystem.applyDamageWithSource(target, this, damageSources().magic(), damage)) {
                target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 90, 1, false, true, true));
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 45, 0, false, true, true));
                provokeRetaliation(target);
            }
        }
        playBossSound(SoundEvents.LIGHTNING_BOLT_THUNDER, 1.1F, 0.72F + (ticks % 23) * 0.004F);
    }

    private void doRoarPulse() {
        Vec3 head = getHeadPosition();
        AABB area = new AABB(head.x - ROAR_RADIUS, head.y - 20.0D, head.z - ROAR_RADIUS,
                head.x + ROAR_RADIUS, head.y + 20.0D, head.z + ROAR_RADIUS);
        for (LivingEntity target : getCombatants(area)) {
            Vec3 away = target.position().subtract(head);
            double distance = away.horizontalDistance();
            if (distance <= ROAR_RADIUS) {
                if (SovereignDamageSystem.applyDamageWithSource(target, this, damageSources().mobAttack(this), 10.0F + getPhase() * 2.0F)) {
                    Vec3 horizontal = new Vec3(away.x, 0.0D, away.z);
                    if (horizontal.lengthSqr() < 1.0E-5D) horizontal = new Vec3(0.0D, 0.0D, 1.0D);
                    Vec3 impulse = horizontal.normalize().scale(1.25D).add(0.0D, 0.34D, 0.0D);
                    target.setDeltaMovement(target.getDeltaMovement().add(impulse));
                    target.hurtMarked = true;
                    provokeRetaliation(target);
                }
            }
        }
        playBossSound(SoundEvents.WARDEN_ROAR, 3.0F, 0.58F);
    }

    /** Keep non-player attackers retaliating after Binah's counterattack lands. */
    private void provokeRetaliation(LivingEntity target) {
        if (target instanceof Mob mob && target != this && target.isAlive()) mob.setTarget(this);
    }

    private void playBossSound(net.minecraft.sounds.SoundEvent sound, float volume, float pitch) {
        if (level() instanceof ServerLevel server) {
            server.playSound(null, getX(), getY(), getZ(), sound, SoundSource.HOSTILE, volume, pitch);
        }
    }

    @Override
    protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
        // All intentional Binah drops are defined by entities/binah.json. Keeping this hook
        // free of unrelated random items prevents a misleading non-Binah drop from replacing it.
        super.dropCustomDeathLoot(source, looting, recentlyHit);
    }

    @Override
    public void die(DamageSource source) {
        super.die(source);
        removeBossbarPlayers();
    }

    @Override
    public void remove(RemovalReason reason) {
        removeBossbarPlayers();
        super.remove(reason);
    }

    private void removeBossbarPlayers() {
        for (ServerPlayer player : new ArrayList<>(bossEvent.getPlayers())) bossEvent.removePlayer(player);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("BinahHealthRevision", 2);
        tag.putBoolean("BinahPhaseTransitionQueued", phaseTransitionQueued);
        tag.putInt("BinahAction", getAction());
        tag.putInt("BinahActionTicks", getActionTicks());
        tag.putInt("BinahPhase", getPhase());
        tag.putInt("BinahGroggy", getGroggy());
        tag.putInt("BinahAttackIndex", attackSequenceIndex);
        tag.putInt("BinahAttackCooldown", attackCooldown);
        tag.putBoolean("BinahInitialSequenceStarted", initialSequenceStarted);
        for (int i = 0; i < plateDamage.length; i++) tag.putFloat("BinahPlateDamage" + i, plateDamage[i]);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        phase = Mth.clamp(tag.getInt("BinahPhase"), 0, 2);
        entityData.set(DATA_PHASE, phase);
        entityData.set(DATA_GROGGY, Mth.clamp(tag.getInt("BinahGroggy"), 0, GROGGY_FULL));
        if (tag.getInt("BinahHealthRevision") < 1) {
            // Older saves were capped at 1,024 HP. Preserve their health percentage when
            // upgrading to the uncapped 35,000 HP implementation.
            float oldHealth = tag.getFloat("Health");
            if (oldHealth > 0.0F && oldHealth <= 1024.5F) {
                setHealth(Mth.clamp(oldHealth * (BINAH_MAX_HEALTH / 1024.0F), 1.0F, BINAH_MAX_HEALTH));
            }
            if (phase < 2 && getHealth() < PHASE_TRANSITION_HEALTH) {
                setHealth(PHASE_TRANSITION_HEALTH);
                phase = 0; // Let the new half-health gate run the complete transformation sequence.
                entityData.set(DATA_PHASE, phase);
            }
        }
        phaseTransitionQueued = tag.getBoolean("BinahPhaseTransitionQueued") || phase == 1;
        attackSequenceIndex = Math.max(0, tag.getInt("BinahAttackIndex"));
        attackCooldown = Math.max(0, tag.getInt("BinahAttackCooldown"));
        initialSequenceStarted = tag.getBoolean("BinahInitialSequenceStarted");
        for (int i = 0; i < plateDamage.length; i++) {
            plateDamage[i] = tag.getFloat("BinahPlateDamage" + i);
            if (plateDamage[i] >= PLATE_DURABILITY) setPlateBroken(i);
        }
        startAction(ACTION_IDLE);
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "binah_controller", 1, this::animationPredicate));
    }

    private software.bernie.geckolib.core.object.PlayState animationPredicate(AnimationState<BinahEntity> state) {
        int current = getAction();
        RawAnimation animation = switch (current) {
            case ACTION_EMERGE -> RawAnimation.begin().thenPlay("emerge");
            case ACTION_BURROW -> RawAnimation.begin().thenPlay("burrow");
            case ACTION_ROAR -> RawAnimation.begin().thenPlay("attack");
            case ACTION_LASER_CHARGE -> RawAnimation.begin().thenLoop("idle2");
            case ACTION_LASER_FIRE -> RawAnimation.begin().thenPlay("attack");
            case ACTION_SUPER_BEAM_CHARGE -> RawAnimation.begin().thenLoop("idle2");
            case ACTION_SUPER_BEAM -> RawAnimation.begin().thenLoop("idle2");
            case ACTION_MISSILE_LOCK, ACTION_MISSILE_TRAVEL, ACTION_SANDSTORM -> RawAnimation.begin().thenLoop("idle2");
            case ACTION_STUN -> RawAnimation.begin().thenLoop("stun");
            default -> getPhase() == 0
                    ? RawAnimation.begin().thenLoop("idle")
                    : RawAnimation.begin().thenLoop("idle2");
        };
        state.setAnimation(animation);
        return software.bernie.geckolib.core.object.PlayState.CONTINUE;
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }

    private record MissileTarget(UUID target, Vec3 position) {}
}
