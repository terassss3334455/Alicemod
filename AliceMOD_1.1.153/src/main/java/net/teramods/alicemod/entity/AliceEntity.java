package net.teramods.alicemod.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.FollowOwnerGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.ai.goal.SitWhenOrderedToGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.OwnerHurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.OwnerHurtTargetGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.AnimationState;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.core.object.PlayState;
import software.bernie.geckolib.util.GeckoLibUtil;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.sovereign.SovereignDamageSystem;
import net.teramods.alicemod.config.AliceConfig;
import net.teramods.alicemod.config.AliceAttributes;
import net.teramods.alicemod.data.AliceData;
import net.teramods.alicemod.data.AliceServerData;
import net.teramods.alicemod.data.AliceStats;
import net.teramods.alicemod.particle.AliceParticleTypes;
import net.teramods.alicemod.particle.AliceVfx;
import net.teramods.alicemod.util.AliceServiceBridge;
import net.teramods.alicemod.block.AliceGraveBlock;
import net.teramods.alicemod.blockentity.AliceGraveBlockEntity;
import net.teramods.alicemod.compat.epicfight.AliceEpicFightPatch;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public class AliceEntity extends TamableAnimal implements GeoEntity {
    private static final EntityDataAccessor<Boolean> BATTLE = SynchedEntityData.defineId(AliceEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> ACTION = SynchedEntityData.defineId(AliceEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> ACTION_TICKS = SynchedEntityData.defineId(AliceEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> CHARGE = SynchedEntityData.defineId(AliceEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> SKILL_LABEL = SynchedEntityData.defineId(AliceEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> HAPPY = SynchedEntityData.defineId(AliceEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> BUFF_MASK = SynchedEntityData.defineId(AliceEntity.class, EntityDataSerializers.INT);

    public static final int ACTION_NONE = 0, ACTION_POSE_IN = 1, ACTION_POSE_OUT = 2, ACTION_EX = 3,
            ACTION_RANGED = 4, ACTION_SPIN = 5, ACTION_GUARD = 6, ACTION_CHARGE = 7;
    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private long nextNormalSkillAt;
    private long rangedCooldownUntil;
    private long critBuffUntil;
    private long critDamageBuffUntil;
    private float critBuff;
    private float critDamageBuff;
    private float normalCritBuff;
    private float normalCritDamageBuff;
    private float subSkillCritBuff;
    private long subSkillBuffUntil;
    private int exLevel = 1;
    private int nsLevel = 1;
    private int ssLevel = 1;
    private final Set<UUID> spinHit = new HashSet<>();
    private Boolean queuedBattleState;
    private int actionAge;
    private int actionPriority;
    private int queuedAction = ACTION_NONE;
    private int queuedActionTicks;
    private int queuedActionPriority;
    private String queuedActionLabel = "";
    private long nextSpinReadyAt;
    private long happyUntil;
    private long nextAutoGuardAt;
    private long nextOrbitDirectionChange;
    private long lastOrbitPathTick;
    private int orbitDirection = 1;
    private LivingEntity lastEpicFightSyncedTarget;
    private boolean graveCreatedOnDeath;
    private static volatile boolean epicFightCompatibilityWarningLogged;
    private static volatile boolean particleCompatibilityWarningLogged;
    private static volatile boolean saveSyncFailureLogged;
    private static volatile boolean targetDamageCompatibilityWarningLogged;

    public AliceEntity(EntityType<? extends TamableAnimal> type, Level level) { super(type, level); }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes().add(Attributes.MAX_HEALTH, 21.0).add(Attributes.ATTACK_DAMAGE, 5.0)
                 .add(Attributes.MOVEMENT_SPEED, 0.29)
                .add(AliceAttributes.DEFENSE.get(), 6.0)
                .add(AliceAttributes.CRIT.get(), 230.0)
                .add(AliceAttributes.DODGE.get(), 170.0)
                .add(AliceAttributes.CRIT_DAMAGE.get(), 2.0)
                .add(Attributes.FOLLOW_RANGE, 85.0).add(Attributes.KNOCKBACK_RESISTANCE, 0.12);
    }

    @Override protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(BATTLE, false);
        entityData.define(ACTION, ACTION_NONE);
        entityData.define(ACTION_TICKS, 0);
        entityData.define(CHARGE, 0);
        entityData.define(SKILL_LABEL, "");
        entityData.define(HAPPY, false);
        entityData.define(BUFF_MASK, 0);
    }

    @Override protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new SitWhenOrderedToGoal(this));
        goalSelector.addGoal(2, new AliceCombatGoal());
        goalSelector.addGoal(3, new FollowOwnerGoal(this, 1.08, 3.0f, 12.0f, false));
        goalSelector.addGoal(4, new RandomStrollGoal(this, 0.78));
        goalSelector.addGoal(5, new LookAtPlayerGoal(this, Player.class, 8.0f));
        goalSelector.addGoal(6, new RandomLookAroundGoal(this));
        // Highest priority: mobs whose current AI target is Alice's owner.
        targetSelector.addGoal(1, new OwnerThreatTargetGoal());
        // Also remember the latest mob that hurt the owner and the mob the owner attacked.
        targetSelector.addGoal(2, new OwnerHurtByTargetGoal(this));
        targetSelector.addGoal(3, new OwnerHurtTargetGoal(this));
        // An enemy that attacks Alice herself is a lower-priority defensive fallback.
        targetSelector.addGoal(4, new HurtByTargetGoal(this));
    }


    /** Finds only mobs that are actually targeting Alice's owner; it does not aggro every nearby monster. */
    private final class OwnerThreatTargetGoal extends Goal {
        private Mob threat;

        OwnerThreatTargetGoal() {
            setFlags(java.util.EnumSet.of(Flag.TARGET));
        }

        @Override public boolean canUse() {
            Player owner = ownerPlayer();
            if (owner == null || !owner.isAlive()) return false;
            double followRange = Math.max(16.0, getAttributeValue(Attributes.FOLLOW_RANGE));
            AABB searchArea = getBoundingBox().inflate(followRange, 8.0, followRange);
            threat = null;
            double closestDistance = Double.MAX_VALUE;
            for (Mob candidate : level().getEntitiesOfClass(Mob.class, searchArea,
                    mob -> mob.isAlive() && mob.getTarget() == owner && !AliceEntity.this.isAlliedTo(mob))) {
                double distance = AliceEntity.this.distanceToSqr(candidate);
                if (distance < closestDistance) {
                    closestDistance = distance;
                    threat = candidate;
                }
            }
            return threat != null;
        }

        @Override public boolean canContinueToUse() {
            Player owner = ownerPlayer();
            return owner != null && owner.isAlive() && threat != null && threat.isAlive()
                    && threat.getTarget() == owner && !AliceEntity.this.isAlliedTo(threat);
        }

        @Override public void start() {
            if (threat != null) setTarget(threat);
        }

        @Override public void stop() {
            if (getTarget() == threat) setTarget(null);
            threat = null;
        }
    }

    private final class AliceCombatGoal extends Goal {
        AliceCombatGoal() { setFlags(java.util.EnumSet.of(Flag.MOVE, Flag.LOOK)); }
        @Override public boolean canUse() { return !isOrderedToSit() && getTarget() != null && getTarget().isAlive(); }
        @Override public boolean canContinueToUse() { return canUse(); }
        @Override public void stop() {
            getNavigation().stop();
            if (!level().isClientSide) {
                clearEpicFightTarget(AliceEntity.this);
            }
            lastEpicFightSyncedTarget = null;
            setAggressive(false);
        }

        @Override public void tick() {
            LivingEntity target = getTarget();
            if (target == null || !target.isAlive()) return;
            getLookControl().setLookAt(target, 34.0f, 34.0f);
            setAggressive(true);
            if (isEpicFightStunned(AliceEntity.this)) {
                getNavigation().stop();
                setAggressive(false);
                return;
            }
            if (!isBattleMode()) {
                setBattleMode(true);
                getNavigation().stop();
                return;
            }
            if (tryAutomaticEx(target)) {
                getNavigation().stop();
                return;
            }
            syncEpicFightTarget(target);
            if (getAction() != ACTION_NONE) { getNavigation().stop(); return; }

            double distance = distanceToSqr(target);
            long gameTime = level().getGameTime();
            boolean targetStunned = isEpicFightStunned(target);

            // Convert the target's temporary down state into a deliberate close-in punish.
            if (targetStunned && distance <= 49.0) {
                if (distance > 8.0) getNavigation().moveTo(target, 1.55);
                else getNavigation().stop();
                if (distance <= 12.25 && gameTime >= nextSpinReadyAt) {
                    startAction(ACTION_SPIN, 30, 72, "ダウン追撃");
                    nextSpinReadyAt = gameTime + 30;
                }
                return;
            }

            if (distance <= 12.25 && gameTime >= nextSpinReadyAt) {
                getNavigation().stop();
                startAction(ACTION_SPIN, 30, 70, "銃身回転攻撃");
                nextSpinReadyAt = gameTime + 38;
                return;
            }

            // Keep a medium-range firing lane and orbit instead of running straight into the target.
            // Re-pathing is throttled to avoid pathfinder churn on multiplayer servers.
            if (distance > 100.0) {
                getNavigation().moveTo(target, 1.48);
            } else if (distance > 18.0) {
                getNavigation().moveTo(target, 1.12);
            } else if (distance > 8.0) {
                if (gameTime >= nextOrbitDirectionChange) {
                    orbitDirection = random.nextBoolean() ? 1 : -1;
                    nextOrbitDirectionChange = gameTime + 42L + random.nextInt(22);
                }
                if (gameTime - lastOrbitPathTick >= 9L || getNavigation().isDone()) {
                    Vec3 away = position().subtract(target.position());
                    away = new Vec3(away.x, 0.0, away.z).normalize();
                    if (away.lengthSqr() < 1.0E-4) away = new Vec3(1.0, 0.0, 0.0);
                    Vec3 tangent = new Vec3(-away.z, 0.0, away.x).scale(orbitDirection);
                    double preferredRadius = 5.6 + (random.nextDouble() * 0.8);
                    Vec3 destination = target.position().add(away.scale(preferredRadius)).add(tangent.scale(2.4));
                    getNavigation().moveTo(destination.x, Math.max(level().getMinBuildHeight(), target.getY()), destination.z, 1.04);
                    lastOrbitPathTick = gameTime;
                }
            } else {
                getNavigation().moveTo(target, 0.92);
            }

            // The rail sidearm is a real attack, not an idle animation: fire only with a clear lane.
            if (distance <= 1600.0 && hasLineOfSight(target) && gameTime >= rangedCooldownUntil) {
                startRangedAttack();
            }
        }
    }

    private void syncEpicFightTarget(LivingEntity target) {
        if (level().isClientSide || target == lastEpicFightSyncedTarget) return;
        try {
            AliceEpicFightPatch patch = EpicFightCapabilities.getEntityPatch(this, AliceEpicFightPatch.class);
            if (patch != null) patch.setAttakTargetSync(target);
            lastEpicFightSyncedTarget = target;
        } catch (RuntimeException | LinkageError failure) {
            logEpicFightCompatibilityFailure(failure);
            lastEpicFightSyncedTarget = target;
        }
    }

    private boolean tryAutomaticEx(LivingEntity target) {
        if (!(level() instanceof ServerLevel server) || target == null || !target.isAlive()
                || getCharge() < 2 || isOrderedToSit() || !hasLineOfSight(target)) return false;
        ServerPlayer owner = getOwnerUUID() == null ? null : server.getServer().getPlayerList().getPlayer(getOwnerUUID());
        AliceBossEntity boss = this instanceof AliceBossEntity value ? value : null;
        long now = System.currentTimeMillis();
        if (boss != null) {
            if (!boss.canUseBossEx(now)) return false;
        } else {
            if (owner == null || !isOwnedBy(owner)) return false;
            if (AliceData.getExCooldownUntil(owner) > now) return false;
        }
        double range = AliceConfig.EX_RANGE.get();
        if (distanceToSqr(target) > range * range) return false;

        // Aim the entity's actual view vector, not just its independently animated head.
        // This keeps the beam direction identical on every client in multiplayer.
        Vec3 aim = target.getBoundingBox().getCenter().subtract(getEyePosition());
        double horizontal = Math.sqrt(aim.x * aim.x + aim.z * aim.z);
        float yaw = (float) (Mth.atan2(aim.z, aim.x) * (180.0 / Math.PI)) - 90.0F;
        float pitch = (float) -(Mth.atan2(aim.y, Math.max(1.0E-5, horizontal)) * (180.0 / Math.PI));
        setYRot(yaw);
        setYHeadRot(yaw);
        setXRot(pitch);
        if (boss == null) return triggerEx(owner);

        int charge = getCharge();
        if (!startAction(ACTION_EX, 102, 100, "レールガン")) return false;
        // The boss uses the same EX action/animation with unknown/default skill level (Lv. ???).
        exLevel = 1;
        ssLevel = 1;
        lastExCharge = charge;
        setCharge(0);
        boss.setBossExCooldownUntil(now + AliceConfig.EX_COOLDOWN_SECONDS.get() * 1000L);
        return true;
    }

    @Override public void tick() {
        super.tick();
        if (!level().isClientSide) {
            if (getOwnerUUID() != null && level() instanceof ServerLevel server) {
                // updateAlice dirties SavedData only when the entity crosses a chunk boundary.
                try { AliceServerData.get(server.getServer()).updateAlice(getOwnerUUID(), this, server); }
                catch (RuntimeException | LinkageError failure) {
                    if (!saveSyncFailureLogged) {
                        saveSyncFailureLogged = true;
                        AliceMOD.LOGGER.error("AliceMOD companion SavedData sync failed; entity ticking will continue", failure);
                    }
                }
            }
            if (isHappy() && level().getGameTime() >= happyUntil) entityData.set(HAPPY, false);
            if (isOrderedToSit()) { setTarget(null); getNavigation().stop(); }
            boolean cinematicLock = this instanceof AliceBossEntity boss && boss.getUltimateTicks() > 0;
            if (!cinematicLock && isBattleMode() && !isOrderedToSit()) tickNormalSkill();
            if (!cinematicLock) tickAction();
            if (!cinematicLock && getCharge() > 0 && tickCount % 3 == 0) {
                double radius = 0.35 + random.nextDouble() * 0.45;
                double angle = random.nextDouble() * Math.PI * 2;
                var aura = getCharge() == 1 ? AliceParticleTypes.BLUE_AURA.get() : AliceParticleTypes.ORANGE_AURA.get();
                safeSendParticles((ServerLevel) level(), aura, getX() + Math.cos(angle) * radius, getY() + random.nextDouble() * 1.6,
                        getZ() + Math.sin(angle) * radius, 2, 0.035, 0.045, 0.035, 0.012);
            }
            if (getTarget() != null && getTarget().isAlive() && isBattleMode()) {
                double d = distanceToSqr(getTarget());
                getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(d > 64 ? 0.39 : d > 16 ? 0.33 : 0.29);
            } else getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.29);
            if (critBuffUntil > 0 && level().getGameTime() >= critBuffUntil) { normalCritBuff = 0; critBuffUntil = 0; }
            if (critDamageBuffUntil > 0 && level().getGameTime() >= critDamageBuffUntil) { normalCritDamageBuff = 0; critDamageBuffUntil = 0; }
            if (subSkillBuffUntil > 0 && level().getGameTime() >= subSkillBuffUntil) { subSkillCritBuff = 0; subSkillBuffUntil = 0; }
            critBuff = normalCritBuff + subSkillCritBuff;
            critDamageBuff = normalCritDamageBuff;
            int mask = (critBuff > 0 ? 1 : 0) | (critDamageBuff > 0 ? 2 : 0) | (isGuarding() ? 4 : 0);
            entityData.set(BUFF_MASK, mask);
        }
    }

    private void tickNormalSkill() {
        long now = level().getGameTime();
        if (nextNormalSkillAt == 0) {
            setCharge(Math.min(2, getCharge() + 1));
            nextNormalSkillAt = now + 500;
            if (getAction() == ACTION_NONE) startAction(ACTION_CHARGE, 30, 20, "エネルギーチャージ");
        } else if (now >= nextNormalSkillAt) {
            nextNormalSkillAt = now + 500;
            int ns = Mth.clamp(nsLevel, 1, 10);
            float[] crit = {0, .17f, .178f, .187f, .221f, .23f, .238f, .272f, .281f, .289f, .323f};
            float[] upgradedCrit = {0, .185f, .195f, .204f, .241f, .25f, .26f, .297f, .306f, .316f, .353f};
            float[] upgradedCritDmg = {0, .148f, .156f, .163f, .193f, .20f, .208f, .237f, .245f, .252f, .282f};
            boolean upgraded = ns > 0;
            normalCritBuff = upgraded ? upgradedCrit[ns] : crit[1];
            normalCritDamageBuff = upgraded ? upgradedCritDmg[ns] : 0;
            critBuff = normalCritBuff + subSkillCritBuff;
            critDamageBuff = normalCritDamageBuff;
            critBuffUntil = now + 400;
            critDamageBuffUntil = now + 400;
            setCharge(Math.min(2, getCharge() + 1));
            if (getAction() == ACTION_NONE) startAction(ACTION_CHARGE, 30, 20, "エネルギーチャージ");
        }
    }

    private void tickAction() {
        int action = getAction();
        if (action == ACTION_NONE) return;
        actionAge++;
        if (level() instanceof ServerLevel visualServer) emitActionVisuals(action, visualServer);
        // A locked action owns movement and animation until its exact end tick.
        // Clear horizontal drift as well as navigation, so a clip cannot slide into another pose.
        getNavigation().stop();
        setDeltaMovement(0, getDeltaMovement().y, 0);
        if (action == ACTION_EX) {
            if (actionAge % 3 == 0 && level() instanceof ServerLevel server) {
                Vec3 emitter = modelAnchor(-5.83768, 8.5681, 20.37574); // bone107: rotating muzzle assembly
                Vec3 core = modelAnchor(-5.83768, 7.2977, 4.32454);      // bone47: energy convergence point
                double jitterX = (random.nextDouble() - 0.5) * 0.22;
                double jitterY = (random.nextDouble() - 0.5) * 0.22;
                double jitterZ = (random.nextDouble() - 0.5) * 0.22;
                safeSendParticles(server, AliceParticleTypes.CHARGE_SPARK.get(), emitter.x + jitterX, emitter.y + jitterY,
                        emitter.z + jitterZ, 5, 0.06, 0.065, 0.06, 0.028);
                // During EX, blue-violet electrical filaments wrap Alice's silhouette rather
                // than replacing the normal charge aura with vanilla particles.
                for (int i = 0; i < 9; i++) {
                    double bodyAngle = random.nextDouble() * Math.PI * 2.0;
                    double bodyRadius = 0.40 + random.nextDouble() * 0.42;
                    double bodyY = 0.12 + random.nextDouble() * 1.62;
                    safeSendParticles(server, (i & 1) == 0 ? AliceParticleTypes.BLUE_ARC.get() : AliceParticleTypes.VIOLET_ARC.get(),
                            getX() + Math.cos(bodyAngle) * bodyRadius, getY() + bodyY,
                            getZ() + Math.sin(bodyAngle) * bodyRadius, 1, 0.012, 0.025, 0.012, 0.006);
                }

                if (actionAge >= 26) {
                    double convergence = actionAge < 82 ? 0.48 : Math.max(0.045, (97.0 - actionAge) / 17.0 * 0.48);
                    for (int i = 0; i < 5; i++) {
                        double angle = random.nextDouble() * Math.PI * 2;
                        double vertical = (random.nextDouble() - 0.5) * convergence * 1.8;
                        safeSendParticles(server, (i & 1) == 0 ? AliceParticleTypes.VIOLET_ARC.get() : AliceParticleTypes.BLUE_ARC.get(),
                                core.x + Math.cos(angle) * convergence, core.y + vertical,
                                core.z + Math.sin(angle) * convergence, 1, 0.035, 0.04, 0.035, 0.018);
                    }
                }
                // Pulsing scope-like floor reticle: layered rings, counter-rotation and radial sparks.
                double pulse = 1.0 + Math.sin(actionAge * 0.17) * 0.16;
                double spin = actionAge * 0.19;
                for (int ring = 0; ring < 3; ring++) {
                    double radius = (ring == 0 ? 0.92 : ring == 1 ? 1.28 : 1.62) * pulse;
                    int dots = ring == 0 ? 12 : ring == 1 ? 16 : 20;
                    for (int i = 0; i < dots; i++) {
                        double angle = (Math.PI * 2 * i / dots) + (ring == 0 ? spin : -spin * 0.72);
                        safeSendParticles(server, ring == 1 ? AliceParticleTypes.BLUE_ARC.get() : AliceParticleTypes.VIOLET_ARC.get(),
                                getX() + Math.cos(angle) * radius, getY() + 0.045 + ring * 0.012,
                                getZ() + Math.sin(angle) * radius, 1, 0.006, 0.004, 0.006, 0.002);
                    }
                }
            }
            // Charge2 is 5.0667s. Fire precisely at 4.85s, retain exclusive animation ownership until it ends.
            if (actionAge == 97) fireExBeam();
            if (actionAge >= 102) finishAction();
        } else if (action == ACTION_RANGED) {
            if (actionAge >= 20) {
                rangedCooldownUntil = level().getGameTime() + (long) AliceConfig.RANGED_COOLDOWN_SECONDS.get() * 20L; // starts AFTER shot3 has completely finished
                finishAction();
            }
        } else if (action == ACTION_SPIN) {
            if (actionAge == 7 || actionAge == 15) hitSpinArc();
            if (actionAge >= 30) finishAction();
        } else if (action == ACTION_GUARD) {
            if (actionAge >= getEntityData().get(ACTION_TICKS)) finishAction();
        } else if (action == ACTION_POSE_IN || action == ACTION_POSE_OUT || action == ACTION_CHARGE) {
            if (actionAge >= getEntityData().get(ACTION_TICKS)) finishAction();
        }
    }

    private void emitActionVisuals(int action, ServerLevel server) {
        if (action == ACTION_EX && actionAge % 18 == 0) {
            Vec3 core = modelAnchor(-5.83768, 7.2977, 4.32454);
            if (actionAge == 18) AliceVfx.custom(server, 20, core, core, 2.2F, getYRot());
            if (actionAge < 80) {
                AliceVfx.ring(server, core, 1.02f + actionAge * .006f, actionAge * .09f);
                AliceVfx.spiral(server, core, 1.18f + actionAge * .008f, actionAge * .12f);
            } else {
                AliceVfx.pillar(server, core, 2.3f + (actionAge - 80) * .08f, actionAge * .08f);
            }
        } else if (action == ACTION_CHARGE && actionAge % 8 == 0) {
            Vec3 center = getEyePosition().add(0, -0.28, 0);
            float chargeScale = .78f + getCharge() * .18f;
            AliceVfx.shards(server, center, 12, .22f, .34f);
            if (actionAge % 16 == 0) AliceVfx.ring(server, center, chargeScale, actionAge * .14f);
            if (actionAge % 24 == 0) AliceVfx.spiral(server, center, chargeScale * 1.1f, actionAge * .11f);
        } else if (action == ACTION_RANGED && (actionAge == 2 || actionAge == 10 || actionAge == 16)) {
            Vec3 muzzle = modelAnchor(-5.83768, 8.5681, 20.37574);
            AliceVfx.flare(server, muzzle, .88f, actionAge * .23f);
            AliceVfx.ring(server, muzzle, .78f, actionAge * .19f);
            AliceVfx.shockwave(server, muzzle, .70f);
            AliceVfx.shards(server, muzzle, 8, .18f, .15f);
        } else if (action == ACTION_SPIN) {
            Vec3 pivot = position().add(0, .78, 0);
            if (actionAge == 4 || actionAge == 12 || actionAge == 20) {
                AliceVfx.spiral(server, pivot, 1.05f + actionAge * .025f, actionAge * .21f);
            }
            if (actionAge == 6 || actionAge == 14) {
                AliceVfx.ring(server, pivot, 1.12f, actionAge * .14f);
                AliceVfx.slash(server, pivot, getYRot(), 1.65f + actionAge * .035f);
                AliceVfx.shockwave(server, position(), .92f + actionAge * .035f);
                AliceVfx.shards(server, pivot, 10, .20f, .18f);
            }
        } else if (action == ACTION_GUARD && (actionAge == 1 || actionAge == 8 || actionAge == 18 || actionAge == 32)) {
            Vec3 look = getLookAngle();
            Vec3 front = position().add(look.x * .82, .95, look.z * .82);
            AliceVfx.ring(server, front, .96f, actionAge * .12f);
            if (actionAge == 1 || actionAge == 18) AliceVfx.shield(server, position().add(0, .95, 0), getYRot(), 1.45f);
            AliceVfx.shards(server, front, 6, .21f, .10f);
            if (actionAge == 1 || actionAge == 8) AliceVfx.flare(server, front, .82f, actionAge * .18f);
        }
    }

    private boolean startAction(int action, int durationTicks, int priority, String label) {
        // Never cut an animation short. A higher-priority request waits in a single-slot
        // queue; the strongest pending action wins (EX > spin > ranged > guard > pose > NS).
        if (getAction() != ACTION_NONE) {
            if (priority <= actionPriority || priority <= queuedActionPriority) return false;
            queuedAction = action;
            queuedActionTicks = durationTicks;
            queuedActionPriority = priority;
            queuedActionLabel = label == null ? "" : label;
            return true;
        }
        activateAction(action, durationTicks, priority, label);
        return true;
    }

    private void activateAction(int action, int durationTicks, int priority, String label) {
        actionPriority = priority;
        actionAge = 0;
        if (action == ACTION_SPIN) spinHit.clear();
        entityData.set(ACTION, action);
        entityData.set(ACTION_TICKS, durationTicks);
        entityData.set(SKILL_LABEL, label == null ? "" : label);
        if (action == ACTION_RANGED) spawnRangedBolt();
    }

    /** Clears every queued/active action so a boss cinematic cannot continue an older attack animation. */
    protected void resetActionForCinematicLock() {
        entityData.set(ACTION, ACTION_NONE);
        entityData.set(ACTION_TICKS, 0);
        entityData.set(SKILL_LABEL, "");
        actionAge = 0;
        actionPriority = 0;
        queuedAction = ACTION_NONE;
        queuedActionTicks = 0;
        queuedActionPriority = 0;
        queuedActionLabel = "";
        queuedBattleState = null;
        getNavigation().stop();
        setDeltaMovement(Vec3.ZERO);
    }

    private void finishAction() {
        int ended = getAction();
        entityData.set(ACTION, ACTION_NONE);
        entityData.set(ACTION_TICKS, 0);
        entityData.set(SKILL_LABEL, "");
        actionAge = 0;
        actionPriority = 0;
        if (ended == ACTION_POSE_IN) entityData.set(BATTLE, true);
        if (ended == ACTION_POSE_OUT) entityData.set(BATTLE, false);

        // Pending high-priority actions execute only after the current clip has completed.
        if (queuedAction != ACTION_NONE) {
            int next = queuedAction;
            int ticks = queuedActionTicks;
            int priority = queuedActionPriority;
            String label = queuedActionLabel;
            queuedAction = ACTION_NONE;
            queuedActionTicks = 0;
            queuedActionPriority = 0;
            queuedActionLabel = "";
            activateAction(next, ticks, priority, label);
            return;
        }
        if (queuedBattleState != null) {
            boolean state = queuedBattleState;
            queuedBattleState = null;
            applyBattleState(state);
        }
    }

    protected Vec3 modelAnchor(double localX, double modelY, double localZ) {
        Vec3 look = getLookAngle();
        Vec3 forward = new Vec3(look.x, 0, look.z).normalize();
        if (forward.lengthSqr() < 1.0E-4) forward = new Vec3(0, 0, 1);
        // Geo model root is at [0, 24, 0]; convert the supplied pixel-space bone pivot to blocks.
        Vec3 right = new Vec3(forward.z, 0, -forward.x);
        return position().add(right.scale(localX / 16.0)).add(0, (24.0 - modelY) / 16.0, 0)
                .add(forward.scale(localZ / 16.0));
    }

    private void spawnRangedBolt() {
        Vec3 direction = getLookAngle().normalize();
        Vec3 muzzle = modelAnchor(-5.83768, 8.5681, 20.37574); // bone107 muzzle assembly
        AliceEnergyBolt bolt = new AliceEnergyBolt(AliceMOD.ENERGY_BOLT.get(), level(), this);
        bolt.setPos(muzzle.x, muzzle.y, muzzle.z);
        bolt.shoot(direction.x, direction.y, direction.z, 1.9f, 0.25f);
        level().addFreshEntity(bolt);
    }

    public void setBattleMode(boolean state) {
        if (!level().isClientSide && getAction() != ACTION_NONE) {
            queuedBattleState = state;
            return;
        }
        applyBattleState(state);
    }
    private void applyBattleState(boolean state) {
        if (state == isBattleMode()) return;
        if (state) {
            startAction(ACTION_POSE_IN, 20, 40, "戦闘モード移行");
            nextNormalSkillAt = 0;
        } else {
            startAction(ACTION_POSE_OUT, 20, 40, "");
            nextNormalSkillAt = 0;
        }
        if (getAction() == ACTION_NONE) entityData.set(BATTLE, state);
    }
    public boolean isBattleMode() { return entityData.get(BATTLE); }
    public int getAction() { return entityData.get(ACTION); }
    public int getActionTicks() { return entityData.get(ACTION_TICKS); }
    public int getCharge() { return entityData.get(CHARGE); }
    public void setCharge(int stage) { entityData.set(CHARGE, Mth.clamp(stage, 0, 2)); }
    public String getSkillLabel() { return entityData.get(SKILL_LABEL); }
    public boolean isHappy() { return entityData.get(HAPPY); }
    public int getBuffMask() { return entityData.get(BUFF_MASK); }

    /** Copies only synchronized visual/action flags into a client-only render proxy. */
    /** Sets the render proxy's stance without starting a server-ticked transition action. */
    public void setVisualBattleMode(boolean state) {
        entityData.set(BATTLE, state);
    }

    public void copyVisualStateFrom(AliceEntity source) {
        if (source == null) {
            entityData.set(BATTLE, false);
            entityData.set(ACTION, ACTION_NONE);
            entityData.set(ACTION_TICKS, 0);
            entityData.set(CHARGE, 0);
            entityData.set(SKILL_LABEL, "");
            entityData.set(HAPPY, false);
            entityData.set(BUFF_MASK, 0);
            return;
        }
        entityData.set(BATTLE, source.isBattleMode());
        entityData.set(ACTION, source.getAction());
        entityData.set(ACTION_TICKS, source.getActionTicks());
        entityData.set(CHARGE, source.getCharge());
        entityData.set(SKILL_LABEL, source.getSkillLabel());
        entityData.set(HAPPY, source.isHappy());
        entityData.set(BUFF_MASK, source.getBuffMask());
    }
    public boolean isGuarding() { return getAction() == ACTION_GUARD; }

    public boolean isPerfectGuardWindow() { return isGuarding() && actionAge <= 10; }

    public boolean isThreatInGuardArc(Entity threat) {
        if (threat == null) return false;
        Vec3 facing = new Vec3(getLookAngle().x, 0.0, getLookAngle().z).normalize();
        Vec3 toward = new Vec3(threat.getX() - getX(), 0.0, threat.getZ() - getZ()).normalize();
        return facing.lengthSqr() > 0.1 && toward.lengthSqr() > 0.1 && facing.dot(toward) >= 0.30;
    }

    /** Starts a short automatic guard in response to a genuine Epic Fight combat hit. */
    public boolean tryAutomaticEpicFightGuard(LivingEntity attacker) {
        if (level().isClientSide || attacker == null || !attacker.isAlive() || !isBattleMode()
                || isOrderedToSit() || isGuarding() || level().getGameTime() < nextAutoGuardAt
                || !isThreatInGuardArc(attacker)) return false;
        boolean started = startAction(ACTION_GUARD, 40, 86, "エピックガード");
        if (started) nextAutoGuardAt = level().getGameTime() + 56L;
        return started;
    }

    public void onSuccessfulEpicFightParry(LivingEntity attacker) {
        if (attacker == null || level().isClientSide) return;
        attacker.knockback(0.68, getX() - attacker.getX(), getZ() - attacker.getZ());
        if (level() instanceof ServerLevel server) {
            Vec3 impact = attacker.getBoundingBox().getCenter();
            AliceVfx.flare(server, impact, .95f, 0.0f);
            AliceVfx.ring(server, impact, 1.35f, 0.0f);
            AliceVfx.shards(server, impact, 14, .24f, .22f);
            AliceVfx.shockwave(server, impact, 1.25f);
            AliceVfx.slash(server, impact, getYRot(), 1.10f);
            safeSendParticles(server, AliceParticleTypes.CHARGE_SPARK.get(), impact.x, impact.y, impact.z, 18, .22, .20, .22, .15);
            server.playSound(null, blockPosition(), net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_RESONATE,
                    SoundSource.PLAYERS, 0.9f, 1.25f + random.nextFloat() * .18f);
        }
    }
    public float getCritBuff() { return critBuff; }
    public float getCritDamageBuff() { return critDamageBuff; }

    private static void safeSendParticles(ServerLevel server, ParticleOptions particle,
                                          double x, double y, double z, int count,
                                          double dx, double dy, double dz, double speed) {
        try { server.sendParticles(particle, x, y, z, count, dx, dy, dz, speed); }
        catch (RuntimeException | LinkageError failure) {
            if (!particleCompatibilityWarningLogged) {
                particleCompatibilityWarningLogged = true;
                AliceMOD.LOGGER.warn("AliceMOD particle fallback failed; combat state remains authoritative", failure);
            }
        }
    }

    private static boolean isEpicFightStunned(LivingEntity entity) {
        try {
            var patch = EpicFightCapabilities.getEntityPatch(entity,
                    yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch.class);
            return patch != null && patch.isStunned();
        } catch (RuntimeException | LinkageError failure) {
            logEpicFightCompatibilityFailure(failure);
            return false;
        }
    }

    private static void clearEpicFightTarget(AliceEntity entity) {
        try {
            AliceEpicFightPatch patch = EpicFightCapabilities.getEntityPatch(entity, AliceEpicFightPatch.class);
            if (patch != null) patch.setAttakTargetSync(null);
        } catch (RuntimeException | LinkageError failure) { logEpicFightCompatibilityFailure(failure); }
    }

    private static void logEpicFightCompatibilityFailure(Throwable failure) {
        if (!epicFightCompatibilityWarningLogged) {
            epicFightCompatibilityWarningLogged = true;
            AliceMOD.LOGGER.warn("Epic Fight compatibility hook is unavailable; AliceMOD falls back to vanilla combat behavior", failure);
        }
    }

    private boolean canUseCombatFor(Player player) {
        return isOwnedBy(player) || (this instanceof AliceAvatarEntity avatar && avatar.isAvatarOwner(player));
    }

    public boolean triggerEx(Player player) {
        if (level().isClientSide || !canUseCombatFor(player) || !isBattleMode() || isOrderedToSit()) return false;
        long now = System.currentTimeMillis();
        if (AliceData.getExCooldownUntil(player) > now) return false;
        int stage = getCharge();
        int previousCharge = stage;
        lastExCharge = stage;
        if (!startAction(ACTION_EX, 102, 100, "レールガン")) return false;
        // Cooldown begins when the server accepts activation, including a queued cast.
        AliceData.setExCooldownUntil(player, now + AliceConfig.EX_COOLDOWN_SECONDS.get() * 1000L);
        exLevel = AliceData.getSkill(player, "ex");
        ssLevel = AliceData.getSkill(player, "ss");
        float[] sub = {0, .121f, .127f, .133f, .157f, .163f, .169f, .193f, .199f, .205f, .229f};
        float mult = previousCharge == 0 ? 1.0f : previousCharge == 1 ? 1.5f : 2.0f;
        subSkillCritBuff = sub[Mth.clamp(ssLevel, 1, 10)] * mult;
        subSkillBuffUntil = level().getGameTime() + 400;
        critBuff = normalCritBuff + subSkillCritBuff;
        setCharge(0);
        return true;
    }

    public boolean triggerRanged(Player player) {
        if (level().isClientSide || !canUseCombatFor(player) || !isBattleMode() || isOrderedToSit()) return false;
        if (level().getGameTime() < rangedCooldownUntil) return false;
        return startRangedAttack();
    }
    private boolean startRangedAttack() {
        if (level().getGameTime() < rangedCooldownUntil) return false;
        return startAction(ACTION_RANGED, 20, 60, "射撃");
    }

    public boolean triggerSpin(Player player) {
        if (level().isClientSide || !canUseCombatFor(player) || !isBattleMode() || isOrderedToSit()) return false;
        return startAction(ACTION_SPIN, 30, 70, "銃身回転攻撃");
    }
    public boolean triggerGuard(Player player) {
        if (level().isClientSide || !canUseCombatFor(player) || !isBattleMode() || isOrderedToSit()) return false;
        return startAction(ACTION_GUARD, 80, 50, "ガード");
    }

    /** Isolate cross-mod target damage hooks so a broken target implementation cannot crash entity ticks. */
    protected final boolean safeDamageTarget(LivingEntity target, DamageSource source, float amount) {
        if (target == null || source == null || !target.isAlive() || !Float.isFinite(amount) || amount <= 0.0F) return false;
        try {
            return SovereignDamageSystem.applyDamageWithSource(target, this, source, amount);
        } catch (RuntimeException | LinkageError failure) {
            if (!targetDamageCompatibilityWarningLogged) {
                targetDamageCompatibilityWarningLogged = true;
                AliceMOD.LOGGER.warn("AliceMOD could not damage an incompatible target entity; the server tick will continue", failure);
            }
            return false;
        }
    }

    private void fireExBeam() {
        if (!(level() instanceof ServerLevel server)) return;
        Vec3 direction = getLookAngle().normalize();
        Vec3 start = getEyePosition().add(direction.scale(0.8));
        int range = AliceConfig.EX_RANGE.get();
        double halfWidth = AliceConfig.EX_WIDTH.get() / 2.0;
        Vec3 fullEnd = start.add(direction.scale(range));
        // The server ray stops at the first solid block; the EX cannot damage through walls.
        var blockHit = level().clip(new ClipContext(start, fullEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        double effectiveRange = blockHit.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                ? range : Math.max(0.0, start.distanceTo(blockHit.getLocation()));
        Vec3 end = start.add(direction.scale(effectiveRange));
        // Visual beam is an emissive 3D tube; collision/damage below remains unchanged.
        AliceVfx.beam(server, start, end, (float)(halfWidth * 2.0));
        AliceVfx.custom(server, 21, start, end, (float)(halfWidth * 2.0), getYRot());
        AliceVfx.shockwave(server, start, 1.35f);
        AABB area = new AABB(start, end).inflate(halfWidth + 1.0);
        Player owner = getOwner() instanceof Player p ? p : null;
        int[] exPercent = {0, 311, 357, 451, 497, 591};
        int skill = Mth.clamp(exLevel, 1, 5);
        double multiplier = exPercent[skill] / 100.0;
        // Charge value was consumed at cast. This value is stored separately for the duration.
        double damage = getAttributeValue(Attributes.ATTACK_DAMAGE) * multiplier * (lastExCharge == 0 ? 1.0 : lastExCharge == 1 ? 1.5 : 2.0);
        for (LivingEntity target : level().getEntitiesOfClass(LivingEntity.class, area,
                e -> e.isAlive() && !isFriendlyTarget(e, owner))) {
            Vec3 rel = target.getBoundingBox().getCenter().subtract(start);
            double along = rel.dot(direction);
            if (along < 0 || along > effectiveRange) continue;
            double lateral = rel.subtract(direction.scale(along)).length();
            if (lateral <= halfWidth + target.getBbWidth() * 0.5) {
                boolean hit = safeDamageTarget(target, damageSources().mobAttack(this), calculateFinalDamage(damage));
                if (hit) {
                    target.setSecondsOnFire(2);
                    Vec3 impact = target.getBoundingBox().getCenter();
                    AliceVfx.flare(server, impact, 1.08f, 0.0f);
                    AliceVfx.ring(server, impact, 1.55f, .12f);
                    AliceVfx.shards(server, impact, 20, .27f, .25f);
                }
            }
        }
        // A short authoritative position recoil preserves the cast lock while still moving Alice back.
        setPos(getX() - direction.x * 0.18, getY(), getZ() - direction.z * 0.18);
        hasImpulse = true;
        // A bright, layered launch corona makes the firing frame read clearly without
        // creating any extra damage hitboxes or excessive per-tick network traffic.
        Vec3 launch = modelAnchor(-5.83768, 7.2977, 4.32454); // bone47
        server.playSound(null, blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.HOSTILE, 1.1f, 1.48f);
        server.playSound(null, blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.HOSTILE, 0.8f, 0.72f);
        AliceVfx.flare(server, launch, 1.55f, 0.0f);
        AliceVfx.ring(server, launch, 1.36f, .24f);
        AliceVfx.spiral(server, launch, 1.72f, .24f);
        for (int i = 0; i < 28; i++) {
            double angle = Math.PI * 2.0 * i / 28.0;
            double radius = 0.38 + (i % 3) * 0.10;
            double vx = Math.cos(angle) * 0.08 + direction.x * 0.035;
            double vz = Math.sin(angle) * 0.08 + direction.z * 0.035;
            safeSendParticles(server, (i & 1) == 0 ? AliceParticleTypes.BLUE_ARC.get() : AliceParticleTypes.VIOLET_ARC.get(),
                    launch.x + Math.cos(angle) * radius, launch.y + (random.nextDouble() - 0.5) * 0.20,
                    launch.z + Math.sin(angle) * radius, 1, vx, 0.035, vz, 0.025);
        }
        safeSendParticles(server, AliceParticleTypes.CHARGE_SPARK.get(), launch.x, launch.y, launch.z,
                18, 0.20, 0.16, 0.20, 0.12);

        // Decorative EX core follows the actual damage ray. Damage is resolved once by the
        // authoritative server-side swept beam above; this projectile is visual-only.
        AliceEnergyBolt core = new AliceEnergyBolt(AliceMOD.ENERGY_BOLT.get(), level(), this);
        core.setCinematic(true);
        core.setNoGravity(true);
        Vec3 coreOrigin = modelAnchor(-5.83768, 7.2977, 4.32454); // bone47
        core.setPos(coreOrigin.x, coreOrigin.y, coreOrigin.z);
        core.shoot(direction.x, direction.y, direction.z, 5.0f, 0.0f);
        server.addFreshEntity(core);
        AliceVfx.impact(server, end, 2.6f);
        for (int i = 0; i < 32; i++) {
            double angle = Math.PI * 2 * i / 32.0;
            double r = 1.4 + random.nextDouble() * 0.35;
            safeSendParticles(server, AliceParticleTypes.BLUE_ARC.get(), getX() + Math.cos(angle) * r, getY() + 0.1,
                    getZ() + Math.sin(angle) * r, 1, 0.01, 0.02, 0.01, 0.01);
        }
    }
    private int lastExCharge;

    /** Prevent Alice's area attacks from griefing players or their allied companions on servers. */
    private boolean isFriendlyTarget(LivingEntity target, Player owner) {
        if (this instanceof AliceBossEntity) return target == this || target.isAlliedTo(this);
        if (this instanceof AliceAvatarEntity avatar) {
            return target == this || (target instanceof Player playerTarget && avatar.isAvatarOwner(playerTarget))
                    || target.isAlliedTo(this);
        }
        if (target == this || target instanceof Player) return true;
        if (owner != null && target == owner) return true;
        if (target.isAlliedTo(this)) return true;
        if (owner != null && target instanceof TamableAnimal tame && tame.isOwnedBy(owner)) return true;
        return target instanceof AliceEntity other && owner != null && other.isOwnedBy(owner);
    }

    private void hitSpinArc() {
        // A swept capsule in front of the rotating barrel (bone139) approximates its contact path
        // on the authoritative server, avoiding client-only pose data for multiplayer hit checks.
        Vec3 look = getLookAngle();
        Vec3 forward = new Vec3(look.x, 0, look.z).normalize();
        if (forward.lengthSqr() < 1.0E-4) forward = new Vec3(0, 0, 1);
        Vec3 origin = position().add(0, 0.85, 0);
        AABB search = new AABB(origin, origin.add(forward.scale(2.7))).inflate(1.45, 1.1, 1.45);
        Player owner = getOwner() instanceof Player p ? p : null;
        for (LivingEntity target : level().getEntitiesOfClass(LivingEntity.class, search,
                e -> e.isAlive() && !isFriendlyTarget(e, owner))) {
            Vec3 relative = target.getBoundingBox().getCenter().subtract(origin);
            double along = relative.dot(forward);
            double lateral = relative.subtract(forward.scale(along)).length();
            if (along < 0.0 || along > 2.7 || lateral > 1.15 + target.getBbWidth() * 0.5) continue;
            if (spinHit.add(target.getUUID())) {
                boolean hit = safeDamageTarget(target, damageSources().mobAttack(this), calculateFinalDamage(getAttributeValue(Attributes.ATTACK_DAMAGE) * 1.45));
                target.knockback(1.1, -forward.x, -forward.z);
                if (hit && level() instanceof ServerLevel server) {
                    Vec3 impact = target.getBoundingBox().getCenter();
                    AliceVfx.flare(server, impact, .78f, 0.0f);
                    AliceVfx.shards(server, impact, 10, .18f, .14f);
                }
            }
        }
    }

    @Override public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
        if (!(target instanceof LivingEntity living)) return super.doHurtTarget(target);
        double damage = calculateFinalDamage(getAttributeValue(Attributes.ATTACK_DAMAGE));
        boolean hit = safeDamageTarget(living, damageSources().mobAttack(this), (float) damage);
        if (hit) {
            doEnchantDamageEffects(this, living);
            living.knockback(0.35, getX() - living.getX(), getZ() - living.getZ());
        }
        return hit;
    }

    public float calculateFinalDamage(double base) {
        // NS and SS increase the critical rating itself (not a flat percentage-point bonus).
        double ratingMultiplier = (1.0 + normalCritBuff) * (1.0 + subSkillCritBuff);
        double chance = Math.min(AliceConfig.MAX_CRIT_CHANCE.get(),
                getAttributeValue(AliceAttributes.CRIT.get()) * ratingMultiplier * AliceConfig.CRIT_RATE_PER_POINT.get());
        if (random.nextDouble() < chance) {
            level().playSound(null, getX(), getY(), getZ(), SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.8f, 1.1f);
            double critDamage = getAttributeValue(AliceAttributes.CRIT_DAMAGE.get()) * (1.0 + normalCritDamageBuff);
            return (float) (base * critDamage);
        }
        return (float) base;
    }

    @Override public InteractionResult mobInteract(Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        if (isOwnedBy(player) && held.is(AliceMOD.TABLET.get())) {
            if (!level().isClientSide) { if (player instanceof ServerPlayer sp) AliceServiceBridge.storeAlice(sp, this); }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (isOwnedBy(player) && held.isEmpty()) {
            if (player.isShiftKeyDown()) {
                if (!level().isClientSide) {
                    setOrderedToSit(!isOrderedToSit());
                    if (isOrderedToSit()) { setTarget(null); getNavigation().stop(); }
                    entityData.set(HAPPY, false);
                }
                return InteractionResult.sidedSuccess(level().isClientSide);
            }
            if (isOrderedToSit()) {
                if (!level().isClientSide) {
                    entityData.set(HAPPY, true);
                    happyUntil = level().getGameTime() + 40;
                    AliceData.addBondXp(player, 8);
                    applyProgression(player);
                    if (player instanceof ServerPlayer serverPlayer) net.teramods.alicemod.network.NetworkHandler.syncTo(serverPlayer);
                    level().playSound(null, getX(), getY(), getZ(), SoundEvents.CAT_PURR, SoundSource.NEUTRAL, 0.7f, 1.15f);
                }
                return InteractionResult.sidedSuccess(level().isClientSide);
            }
        }
        return super.mobInteract(player, hand);
    }

    @Override public void die(DamageSource source) {
        if (!level().isClientSide && !graveCreatedOnDeath && getOwnerUUID() != null && level() instanceof ServerLevel server) {
            graveCreatedOnDeath = true;
            UUID ownerId = getOwnerUUID();
            AliceServerData data = AliceServerData.get(server.getServer());
            data.clearAlice(ownerId);
            UUID graveId = UUID.randomUUID();
            BlockPos gravePos = findGravePlacement(server);
            boolean graveCreated = false;
            if (gravePos != null) {
                Direction facing = Direction.fromYRot(getYRot());
                BlockState graveState = AliceMOD.GRAVE_BLOCK.get().defaultBlockState().setValue(AliceGraveBlock.FACING, facing);
                if (server.setBlock(gravePos, graveState, 3)) {
                    BlockEntity raw = server.getBlockEntity(gravePos);
                    if (raw instanceof AliceGraveBlockEntity graveBlock) {
                        graveBlock.setMemorial(ownerId, graveId);
                        server.sendBlockUpdated(gravePos, graveState, graveState, 3);
                        data.registerGrave(ownerId, graveId, server, gravePos);
                        graveCreated = true;
                        Vec3 memorialCenter = new Vec3(gravePos.getX() + .5, gravePos.getY() + .8, gravePos.getZ() + .5);
                        AliceVfx.flare(server, memorialCenter, 1.12f, 0.0f);
                        AliceVfx.ring(server, memorialCenter.add(0, -.45, 0), 1.18f, 0.0f);
                        AliceVfx.shards(server, memorialCenter, 12, .20f, .18f);
                    } else {
                        server.removeBlock(gravePos, false);
                    }
                }
            }
            if (!graveCreated) {
                // Extremely unusual worlds (void, fully protected chunks, or no safe floor)
                // still receive a persistent fallback memorial instead of silently losing it.
                AliceGraveEntity fallback = new AliceGraveEntity(AliceMOD.GRAVE.get(), server);
                fallback.setOwnerId(ownerId);
                fallback.setPos(getX(), getY(), getZ());
                if (server.addFreshEntity(fallback)) {
                    graveId = fallback.getUUID();
                    data.registerGrave(ownerId, fallback, server);
                    graveCreated = true;
                }
            }
            ServerPlayer owner = server.getServer().getPlayerList().getPlayer(ownerId);
            if (owner != null) {
                AliceData.setAliceUuid(owner, null);
                AliceData.setActiveGrave(owner, graveCreated ? graveId : null);
            }
            if (!graveCreated) {
                AliceMOD.LOGGER.error("Could not create Alice memorial for owner {} at {}. No safe loaded position or fallback entity was available.", ownerId, gravePos);
            }
        }
        super.die(source);
    }

    private BlockPos findGravePlacement(ServerLevel server) {
        BlockPos origin = blockPosition();
        for (int radius = 0; radius <= 8; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    for (int dy : new int[]{0, 1, -1, 2, -2, 3, -3}) {
                        BlockPos candidate = origin.offset(dx, dy, dz);
                        if (candidate.getY() <= server.getMinBuildHeight() || candidate.getY() >= server.getMaxBuildHeight()) continue;
                        if (!server.hasChunkAt(candidate)) continue;
                        BlockState existing = server.getBlockState(candidate);
                        BlockState below = server.getBlockState(candidate.below());
                        if (existing.canBeReplaced() && below.isFaceSturdy(server, candidate.below(), Direction.UP)) return candidate;
                    }
                }
            }
        }
        // A safe empty block immediately above the death location is preferred even in
        // mid-air combat, so the grave is not lost merely because the player died airborne.
        BlockPos deathTile = origin.above();
        if (deathTile.getY() < server.getMaxBuildHeight() && server.hasChunkAt(deathTile)
                && server.getBlockState(deathTile).canBeReplaced()) return deathTile;

        // Last attempt at the local surface, still never overwrite a solid block.
        BlockPos surface = server.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, origin);
        if (surface.getY() > server.getMinBuildHeight() && surface.getY() < server.getMaxBuildHeight()
                && server.hasChunkAt(surface) && server.getBlockState(surface).canBeReplaced()
                && server.getBlockState(surface.below()).isFaceSturdy(server, surface.below(), Direction.UP)) return surface;

        // A final bounded fallback searches the surrounding loaded area for the nearest
        // safe floor tile; it never replaces a solid block or force-loads another chunk.
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -16; dx <= 16; dx++) {
            for (int dz = -16; dz <= 16; dz++) {
                BlockPos column = origin.offset(dx, 0, dz);
                if (!server.hasChunkAt(column)) continue;
                BlockPos candidate = server.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
                if (candidate.getY() <= server.getMinBuildHeight() || candidate.getY() >= server.getMaxBuildHeight()) continue;
                if (!server.getBlockState(candidate).canBeReplaced()
                        || !server.getBlockState(candidate.below()).isFaceSturdy(server, candidate.below(), Direction.UP)) continue;
                double distance = candidate.distSqr(origin);
                if (distance < bestDistance) { best = candidate.immutable(); bestDistance = distance; }
            }
        }
        return best;
    }

    public void applyProgression(Player owner) {
        AliceStats.Values stats = AliceStats.calculate(owner);
        exLevel = AliceData.getSkill(owner, "ex");
        nsLevel = AliceData.getSkill(owner, "ns");
        ssLevel = AliceData.getSkill(owner, "ss");
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(Math.max(1, stats.health()));
        getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(Math.max(1, stats.attack()));
        getAttribute(AliceAttributes.DEFENSE.get()).setBaseValue(Math.max(0, stats.defense()));
        getAttribute(AliceAttributes.CRIT.get()).setBaseValue(stats.crit());
        getAttribute(AliceAttributes.CRIT_DAMAGE.get()).setBaseValue(stats.critDamage());
        getAttribute(AliceAttributes.DODGE.get()).setBaseValue(stats.dodge());
        if (tickCount < 2) setHealth(getMaxHealth());
        else setHealth(Math.min(getHealth(), getMaxHealth()));
    }
    private Player ownerPlayer() { return getOwner() instanceof Player p ? p : null; }

    @Override public MobType getMobType() { return MobType.UNDEFINED; }
    @Override public AgeableMob getBreedOffspring(ServerLevel level, AgeableMob other) { return null; }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putBoolean("AliceBattle", isBattleMode()); tag.putInt("AliceCharge", getCharge());
        tag.putLong("NextNormalSkill", nextNormalSkillAt); tag.putLong("RangedCooldown", rangedCooldownUntil);
        tag.putLong("CritBuffUntil", critBuffUntil); tag.putFloat("CritBuff", critBuff); tag.putFloat("CritDamageBuff", critDamageBuff);
        tag.putLong("CritDamageBuffUntil", critDamageBuffUntil);
        tag.putInt("ExLevel", exLevel); tag.putInt("NsLevel", nsLevel); tag.putInt("SsLevel", ssLevel);
        tag.putFloat("NormalCritBuff", normalCritBuff); tag.putFloat("NormalCritDamageBuff", normalCritDamageBuff);
        tag.putFloat("SubSkillCritBuff", subSkillCritBuff); tag.putLong("SubSkillBuffUntil", subSkillBuffUntil);
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        entityData.set(BATTLE, tag.getBoolean("AliceBattle")); entityData.set(CHARGE, Mth.clamp(tag.getInt("AliceCharge"), 0, 2));
        nextNormalSkillAt = tag.getLong("NextNormalSkill"); rangedCooldownUntil = tag.getLong("RangedCooldown");
        critBuffUntil = tag.getLong("CritBuffUntil"); critBuff = tag.getFloat("CritBuff");
        critDamageBuff = tag.getFloat("CritDamageBuff"); critDamageBuffUntil = tag.getLong("CritDamageBuffUntil");
        exLevel = Mth.clamp(tag.getInt("ExLevel") == 0 ? 1 : tag.getInt("ExLevel"), 1, 5);
        nsLevel = Mth.clamp(tag.getInt("NsLevel") == 0 ? 1 : tag.getInt("NsLevel"), 1, 10);
        ssLevel = Mth.clamp(tag.getInt("SsLevel") == 0 ? 1 : tag.getInt("SsLevel"), 1, 10);
        normalCritBuff = tag.getFloat("NormalCritBuff"); normalCritDamageBuff = tag.getFloat("NormalCritDamageBuff");
        subSkillCritBuff = tag.getFloat("SubSkillCritBuff"); subSkillBuffUntil = tag.getLong("SubSkillBuffUntil");
        critBuff = normalCritBuff + subSkillCritBuff; critDamageBuff = normalCritDamageBuff;
    }

    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        // The charge and EX clips contain particle_effects keyframes in the Blockbench
        // animation. Register a client-local handler so GeckoLib can execute those cues
        // instead of reporting that alice_controller has no particle handler.
        controllers.add(new AnimationController<>(this, "alice_controller", 1, this::animationPredicate)
                .setParticleKeyframeHandler(event -> emitAnimationParticleKeyframe()));
    }

    /** Render-side burst for the particle_effects markers embedded in Alice's charge clips. */
    private void emitAnimationParticleKeyframe() {
        if (!level().isClientSide || !isAlive()) return;
        try {
            Vec3 center = getEyePosition().add(getViewVector(1.0F).scale(0.12)).add(0.0, -0.30, 0.0);
            RandomSource rng = getRandom();

            // A small prismatic core and a sparse 3D halo keep the authored keyframes
            // visible without duplicating the denser server-driven EX/charge VFX.
            level().addParticle(AliceParticleTypes.PRISMATIC_FLARE.get(),
                    center.x, center.y, center.z, 0.0, 0.0, 0.0);
            for (int i = 0; i < 10; i++) {
                double angle = (Math.PI * 2.0 * i / 10.0) + rng.nextDouble() * 0.18;
                double radius = 0.22 + rng.nextDouble() * 0.34;
                double yOffset = (rng.nextDouble() - 0.5) * 0.82;
                double x = center.x + Math.cos(angle) * radius;
                double y = center.y + yOffset;
                double z = center.z + Math.sin(angle) * radius;
                double outward = 0.018 + rng.nextDouble() * 0.026;
                double vx = Math.cos(angle) * outward;
                double vy = (rng.nextDouble() - 0.35) * 0.035;
                double vz = Math.sin(angle) * outward;
                var particle = switch (i % 3) {
                    case 0 -> AliceParticleTypes.BLUE_ARC.get();
                    case 1 -> AliceParticleTypes.VIOLET_ARC.get();
                    default -> AliceParticleTypes.CYAN_SHARD.get();
                };
                level().addParticle(particle, x, y, z, vx, vy, vz);
            }
        } catch (RuntimeException | LinkageError failure) {
            if (!particleCompatibilityWarningLogged) {
                particleCompatibilityWarningLogged = true;
                AliceMOD.LOGGER.warn("Alice animation particle keyframe failed; animation and gameplay will continue", failure);
            }
        }
    }
    private <T extends software.bernie.geckolib.core.animatable.GeoAnimatable> PlayState animationPredicate(AnimationState<T> state) {
        int action = getAction();
        if (action == ACTION_EX) state.setAnimation(RawAnimation.begin().thenPlayAndHold("charge2"));
        else if (action == ACTION_RANGED) state.setAnimation(RawAnimation.begin().thenPlayAndHold("shot3"));
        else if (action == ACTION_SPIN) state.setAnimation(RawAnimation.begin().thenPlayAndHold("shot2"));
        else if (action == ACTION_GUARD) state.setAnimation(RawAnimation.begin().thenLoop("guard"));
        else if (action == ACTION_POSE_IN) state.setAnimation(RawAnimation.begin().thenPlayAndHold("setpose"));
        else if (action == ACTION_POSE_OUT) state.setAnimation(RawAnimation.begin().thenPlayAndHold("setpose_reverse"));
        else if (action == ACTION_CHARGE) state.setAnimation(RawAnimation.begin().thenPlayAndHold("charge"));
        else if (isOrderedToSit()) state.setAnimation(RawAnimation.begin().thenPlayAndHold("sneak"));
        else {
            // The transformed-player render proxy is updated from Player each render frame,
            // not inserted/ticked as a world entity. Its animation must therefore use the
            // copied horizontal velocity as a locomotion source instead of GeckoLib's
            // world-tick-only state.isMoving() flag.
            double horizontalMotion = getDeltaMovement().horizontalDistanceSqr();
            boolean moving = state.isMoving() || horizontalMotion > 0.0004D;
            boolean running = isSprinting() || horizontalMotion > 0.065D;
            if (isBattleMode()) {
                if (moving) state.setAnimation(RawAnimation.begin().thenLoop(running ? "runbattle" : "walkbattle"));
                else state.setAnimation(RawAnimation.begin().thenPlayAndHold("setpose"));
            } else if (moving) {
                state.setAnimation(RawAnimation.begin().thenLoop(running ? "run" : "walk"));
            } else state.setAnimation(RawAnimation.begin().thenLoop("idle"));
        }
        return PlayState.CONTINUE;
    }
    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
}
