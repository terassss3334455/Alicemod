package net.teramods.alicemod.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceAttributes;
import net.teramods.alicemod.entity.AliceEnergyBolt;
import net.teramods.alicemod.network.AliceVfxPacket;
import net.teramods.alicemod.network.NetworkHandler;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Raid-boss version of Tendo Alice. It intentionally reuses AliceEntity's combat actions,
 * GeckoLib animation controller, model anchors and projectile/beam implementation.
 */
public final class AliceBossEntity extends AliceEntity {
    public static final float TOTAL_HEALTH = 50_000.0F;
    public static final float HEALTH_PER_GAUGE = 5_000.0F;
    public static final float DAMAGE_CAP_PER_HIT = 15.0F;
    public static final double DEFENSE_VALUE = 1_000.0D;
    public static final double ATTACK_VALUE = 10_000.0D;
    public static final int ULTIMATE_CHARGE_TICKS = 20 * 10;
    public static final int ULTIMATE_FIRE_TICKS = 20 * 5;
    public static final double ULTIMATE_BEAM_RANGE = 200.0D;
    public static final double ULTIMATE_BEAM_RADIUS = 3.0D;
    private static final double BOSSBAR_RANGE = 160.0D;

    private static final EntityDataAccessor<Integer> DATA_ULTIMATE_TICKS =
            SynchedEntityData.defineId(AliceBossEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DATA_BEAM_LENGTH =
            SynchedEntityData.defineId(AliceBossEntity.class, EntityDataSerializers.FLOAT);

    private static final BossEvent.BossBarColor[] GAUGE_COLORS = {
            BossEvent.BossBarColor.RED, BossEvent.BossBarColor.YELLOW,
            BossEvent.BossBarColor.GREEN, BossEvent.BossBarColor.BLUE,
            BossEvent.BossBarColor.PURPLE, BossEvent.BossBarColor.PINK,
            BossEvent.BossBarColor.WHITE, BossEvent.BossBarColor.RED,
            BossEvent.BossBarColor.BLUE, BossEvent.BossBarColor.PURPLE
    };

    private final ServerBossEvent segmentedBossBar = new ServerBossEvent(
            Component.translatable("boss.alicemod.alice_boss.title"),
            BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);
    private int railgunEntityId = -1;
    private int lastDisplayedGauge = 10;
    private boolean finalUltimatePending;
    private DamageSource finalDeathSource;
    private float ultimateLockedHealth = -1.0F;
    private long bossExCooldownUntilMillis;
    private final Set<UUID> ultimateHit = new HashSet<>();

    public AliceBossEntity(EntityType<? extends AliceBossEntity> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setCanPickUpLoot(false);
        setHealth(TOTAL_HEALTH);
        setBattleMode(true);
    }

    public static AttributeSupplier.Builder createBossAttributes() {
        return Mob.createMobAttributes()
                // Vanilla MAX_HEALTH is capped at 1024. getAttributeValue() below supplies 50,000 for this entity only.
                .add(Attributes.MAX_HEALTH, 1024.0D)
                .add(Attributes.ATTACK_DAMAGE, ATTACK_VALUE)
                .add(Attributes.MOVEMENT_SPEED, 0.29D)
                .add(Attributes.FOLLOW_RANGE, 192.0D)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0D)
                .add(Attributes.ARMOR, 30.0D)
                .add(Attributes.ARMOR_TOUGHNESS, 20.0D)
                .add(AliceAttributes.DEFENSE.get(), DEFENSE_VALUE)
                .add(AliceAttributes.CRIT.get(), 230.0D)
                .add(AliceAttributes.CRIT_DAMAGE.get(), 2.0D)
                .add(AliceAttributes.DODGE.get(), 0.0D);
    }

    @Override
    public double getAttributeValue(Attribute attribute) {
        if (attribute == Attributes.MAX_HEALTH) return TOTAL_HEALTH;
        return super.getAttributeValue(attribute);
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(DATA_ULTIMATE_TICKS, 0);
        entityData.define(DATA_BEAM_LENGTH, 0.0F);
    }

    @Override
    protected void registerGoals() {
        super.registerGoals();
        targetSelector.addGoal(0, new NearestAttackableTargetGoal<>(this, Player.class, 10, true, false,
                target -> target instanceof Player player && player.isAlive() && !player.isCreative() && !player.isSpectator()));
        targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(this, Monster.class, 10, true, false,
                mob -> mob.isAlive() && mob != this && !mob.isAlliedTo(this)));
    }

    @Override
    public void tick() {
        // Some combat mods write health directly instead of using hurt(). Restore the locked
        // health before LivingEntity processes death timers whenever the ultimate is active.
        if (!level().isClientSide && isUltimateInvulnerable()) restoreUltimateHealth();
        super.tick();
        if (level().isClientSide) return;

        if (!isBattleMode() && getUltimateTicks() == 0) setBattleMode(true);
        if (getUltimateTicks() > 0) tickUltimate();
        updateSegmentedBossBar();
    }

    @Override
    public void travel(Vec3 travelVector) {
        if (getUltimateTicks() > 0) {
            setDeltaMovement(Vec3.ZERO);
            return;
        }
        super.travel(travelVector);
    }

    /** Unconditionally rejects even armor-piercing and bypass-invulnerability sources mid-ultimate. */
    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return isUltimateInvulnerable() || super.isInvulnerableTo(source);
    }

    /** External mods which directly set health cannot reduce the boss during its cinematic lock. */
    @Override
    public void setHealth(float health) {
        if (isUltimateInvulnerable() && ultimateLockedHealth > 0.0F
                && (!Float.isFinite(health) || health < ultimateLockedHealth)) {
            super.setHealth(ultimateLockedHealth);
            return;
        }
        super.setHealth(health);
    }

    public boolean isUltimateInvulnerable() {
        return getUltimateTicks() > 0;
    }

    public void restoreUltimateHealth() {
        // Do not rely on isAlive(): a bypassing mod may already have set health to zero
        // before this repair runs. The locked value is restored before death can complete.
        if (isUltimateInvulnerable() && ultimateLockedHealth > 0.0F
                && (!Float.isFinite(getHealth()) || getHealth() < ultimateLockedHealth)) {
            super.setHealth(ultimateLockedHealth);
        }
    }

    /** Every incoming damage source is capped before armor/defense calculations. */
    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (level().isClientSide || !isAlive() || source == null || !Float.isFinite(amount)
                || amount <= 0.0F || getUltimateTicks() > 0) return false;
        float oldHealth = getHealth();
        boolean finalGaugeHit = oldHealth <= DAMAGE_CAP_PER_HIT;
        // Hold the final segment at a tiny positive value while it performs its tenth ultimate.
        // The damage itself is still capped at 15; failed/blocked hits restore the original health.
        if (finalGaugeHit) setHealth(DAMAGE_CAP_PER_HIT + 1.0F);
        boolean damaged;
        try {
            damaged = super.hurt(source, Math.min(DAMAGE_CAP_PER_HIT, amount));
        } catch (RuntimeException | LinkageError failure) {
            if (finalGaugeHit && isAlive()) setHealth(oldHealth);
            throw failure;
        }
        if (!damaged) {
            if (finalGaugeHit && isAlive()) setHealth(oldHealth);
            return false;
        }
        int oldGauge = gaugeCount(oldHealth);
        int newGauge = gaugeCount(getHealth());
        if (finalGaugeHit) {
            finalDeathSource = source;
            beginUltimate(0);
        } else if (newGauge < oldGauge && getHealth() > 0.0F) {
            beginUltimate(newGauge);
        }
        updateSegmentedBossBar();
        return true;
    }

    /** Boss melee uses the requested fixed attack value; Alice's companion crit multipliers do not inflate it. */
    @Override
    public float calculateFinalDamage(double base) {
        return (float) base;
    }

    public int getUltimateTicks() { return entityData.get(DATA_ULTIMATE_TICKS); }
    public float getUltimateBeamLength() { return entityData.get(DATA_BEAM_LENGTH); }
    public boolean isUltimateFiring() { return getUltimateTicks() > ULTIMATE_CHARGE_TICKS; }
    public boolean canUseBossEx(long nowMillis) { return nowMillis >= bossExCooldownUntilMillis; }
    public void setBossExCooldownUntil(long value) { bossExCooldownUntilMillis = Math.max(0L, value); }

    public Vec3 getUltimateMuzzlePosition(float partialTick) {
        return modelAnchor(-5.83768, 8.5681, 20.37574);
    }

    private static int gaugeCount(float health) {
        if (health <= 0.0F) return 0;
        return Mth.clamp((int) Math.ceil(health / HEALTH_PER_GAUGE), 1, 10);
    }

    private void beginUltimate(int remainingGauges) {
        if (getUltimateTicks() > 0 || remainingGauges < 0 || remainingGauges > 9) return;
        finalUltimatePending = remainingGauges == 0;
        ultimateLockedHealth = getHealth();
        resetActionForCinematicLock();
        entityData.set(DATA_ULTIMATE_TICKS, 1);
        entityData.set(DATA_BEAM_LENGTH, 0.0F);
        setNoAi(true);
        getNavigation().stop();
        setDeltaMovement(Vec3.ZERO);
        ultimateHit.clear();
        setCharge(0);
        spawnUltimateRailgun();
        if (level() instanceof ServerLevel server) {
            repelEntitiesAtUltimateStart(server);
            Vec3 muzzle = getUltimateMuzzlePosition(1.0F);
            net.teramods.alicemod.particle.AliceVfx.custom(server, 22, muzzle, muzzle, 2.8F, getYRot());
            sendMeshCue(server, muzzle, 2.1F, 0); // initial weapon-core pulse
            server.playSound(null, getX(), getY(), getZ(), net.minecraft.sounds.SoundEvents.BEACON_ACTIVATE,
                    net.minecraft.sounds.SoundSource.HOSTILE, 3.0F, 0.72F);
        }
    }


    /** The weapon's materialization releases a strong radial pressure wave within 15 blocks. */
    private void repelEntitiesAtUltimateStart(ServerLevel server) {
        AABB radius = getBoundingBox().inflate(15.0D, 15.0D, 15.0D);
        for (Entity entity : server.getEntities(this, radius,
                candidate -> candidate.isAlive() && candidate != this && candidate.distanceToSqr(this) <= 225.0D)) {
            Vec3 away = entity.position().subtract(position());
            Vec3 horizontal = new Vec3(away.x, 0.0D, away.z);
            if (horizontal.lengthSqr() < 1.0E-5D) horizontal = new Vec3(1.0D, 0.0D, 0.0D);
            horizontal = horizontal.normalize();
            Vec3 current = entity.getDeltaMovement();
            entity.setDeltaMovement(current.x + horizontal.x * 2.8D,
                    Math.max(current.y, 0.45D) + 0.85D, current.z + horizontal.z * 2.8D);
            entity.hurtMarked = true;
        }
        server.playSound(null, getX(), getY(), getZ(), net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE,
                net.minecraft.sounds.SoundSource.HOSTILE, 2.5F, 1.25F);
    }

    private void tickUltimate() {
        int ticks = getUltimateTicks() + 1;
        entityData.set(DATA_ULTIMATE_TICKS, ticks);
        getNavigation().stop();
        setDeltaMovement(Vec3.ZERO);
        setNoAi(true);
        aimAtCurrentThreat();
        updateUltimateRailgun();

        if (ticks <= ULTIMATE_CHARGE_TICKS) {
            // A subtle server-side cue updates the client mesh renderer without vanilla particles.
            if (ticks % 10 == 0 && level() instanceof ServerLevel server) {
                sendMeshCue(server, getUltimateMuzzlePosition(1.0F), 1.0F + ticks / 80.0F, 0);
                if (ticks == 140) {
                    server.playSound(null, getX(), getY(), getZ(), net.minecraft.sounds.SoundEvents.GLASS_BREAK,
                            net.minecraft.sounds.SoundSource.HOSTILE, 2.5F, 0.55F);
                }
            }
        } else if (ticks <= ULTIMATE_CHARGE_TICKS + ULTIMATE_FIRE_TICKS) {
            Vec3 start = getUltimateMuzzlePosition(1.0F);
            Vec3 direction = getLookAngle().normalize();
            Vec3 end = start.add(direction.scale(ULTIMATE_BEAM_RANGE));
            BlockHitResult block = level().clip(new ClipContext(start, end,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
            if (block.getType() != BlockHitResult.Type.MISS) end = block.getLocation();
            double length = Math.max(0.0D, start.distanceTo(end));
            entityData.set(DATA_BEAM_LENGTH, (float) length);
            if (level() instanceof ServerLevel server && (ticks == ULTIMATE_CHARGE_TICKS + 1 || ticks % 4 == 1)) {
                net.teramods.alicemod.particle.AliceVfx.custom(server, 23, start, end, 6.0F, getYRot());
            }
            if (ticks == ULTIMATE_CHARGE_TICKS + 1 && level() instanceof ServerLevel server) {
                sendMeshCue(server, start, 3.2F, 9); // spatial glass/energy fragments at beam ignition
                server.playSound(null, getX(), getY(), getZ(), net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE,
                        net.minecraft.sounds.SoundSource.HOSTILE, 4.0F, 0.6F);
            }
            applyUltimateBeam(start, direction, length);
        } else {
            finishUltimate();
        }
    }

    private void aimAtCurrentThreat() {
        LivingEntity target = getTarget();
        if (target == null || !target.isAlive() || isAlliedTo(target)) {
            target = null;
            AABB search = getBoundingBox().inflate(192.0D, 96.0D, 192.0D);
            for (LivingEntity candidate : level().getEntitiesOfClass(LivingEntity.class, search,
                    entity -> entity != this && entity.isAlive() && !entity.isAlliedTo(this)
                            && (entity instanceof Monster || (entity instanceof Player player
                            && !player.isCreative() && !player.isSpectator())))) {
                if (target == null || distanceToSqr(candidate) < distanceToSqr(target)) target = candidate;
            }
            if (target != null) setTarget(target);
        }
        if (target == null) return;
        Vec3 aim = target.getBoundingBox().getCenter().subtract(getEyePosition());
        double horizontal = Math.sqrt(aim.x * aim.x + aim.z * aim.z);
        float yaw = (float) (Mth.atan2(aim.z, aim.x) * (180.0D / Math.PI)) - 90.0F;
        float pitch = (float) -(Mth.atan2(aim.y, Math.max(1.0E-5D, horizontal)) * (180.0D / Math.PI));
        setYRot(yaw);
        setYHeadRot(yaw);
        setYBodyRot(yaw);
        setXRot(Mth.clamp(pitch, -75.0F, 75.0F));
    }

    private void applyUltimateBeam(Vec3 start, Vec3 direction, double length) {
        if (!(level() instanceof ServerLevel server) || length <= 0.0D) return;
        Vec3 normalized = direction.normalize();
        AABB beamArea = new AABB(start, start.add(normalized.scale(length))).inflate(ULTIMATE_BEAM_RADIUS + 1.5D);
        for (LivingEntity target : server.getEntitiesOfClass(LivingEntity.class, beamArea,
                entity -> entity != this && entity.isAlive() && !entity.isAlliedTo(this))) {
            Vec3 relative = target.getBoundingBox().getCenter().subtract(start);
            double along = relative.dot(normalized);
            if (along < 0.0D || along > length) continue;
            double radial = relative.subtract(normalized.scale(along)).length();
            if (radial > ULTIMATE_BEAM_RADIUS + target.getBbWidth() * 0.5D) continue;
            if (ultimateHit.add(target.getUUID())) {
                boolean hit = safeDamageTarget(target, damageSources().mobAttack(this), (float) ATTACK_VALUE);
                if (hit) {
                    sendMeshCue(server, target.getBoundingBox().getCenter(), 2.4F, 8); // pure mesh impact; no vanilla particles
                    target.setSecondsOnFire(2);
                } else {
                    // A blocked/invulnerable entity may become damageable later in the five-second beam.
                    ultimateHit.remove(target.getUUID());
                }
            }
        }
    }

    private void spawnUltimateRailgun() {
        if (!(level() instanceof ServerLevel server)) return;
        AliceUltimateRailgunEntity gun = new AliceUltimateRailgunEntity(AliceMOD.ALICE_ULTIMATE_RAILGUN.get(), level());
        gun.setPos(getX(), getY() + 1.0D, getZ());
        gun.setYRot(getYRot());
        gun.setXRot(getXRot());
        gun.setLifeTicks(ULTIMATE_CHARGE_TICKS + ULTIMATE_FIRE_TICKS + 30);
        if (server.addFreshEntity(gun)) railgunEntityId = gun.getId();
    }

    private void updateUltimateRailgun() {
        if (!(level() instanceof ServerLevel)) return;
        Entity entity = railgunEntityId < 0 ? null : level().getEntity(railgunEntityId);
        if (entity instanceof AliceUltimateRailgunEntity gun && gun.isAlive()) {
            Vec3 muzzle = getUltimateMuzzlePosition(1.0F);
            gun.setPos(muzzle.x, muzzle.y, muzzle.z);
            gun.setYRot(getYRot());
            gun.setXRot(getXRot());
            gun.setYHeadRot(getYRot());
        }
    }

    private void finishUltimate() {
        entityData.set(DATA_ULTIMATE_TICKS, 0);
        ultimateLockedHealth = -1.0F;
        entityData.set(DATA_BEAM_LENGTH, 0.0F);
        setNoAi(false);
        removeUltimateRailgun();
        ultimateHit.clear();
        setDeltaMovement(Vec3.ZERO);
        if (level() instanceof ServerLevel server) {
            server.playSound(null, getX(), getY(), getZ(), net.minecraft.sounds.SoundEvents.BEACON_DEACTIVATE,
                    net.minecraft.sounds.SoundSource.HOSTILE, 2.2F, 0.85F);
        }
        if (finalUltimatePending && isAlive()) {
            finalUltimatePending = false;
            DamageSource finishingSource = finalDeathSource;
            finalDeathSource = null;
            die(finishingSource != null ? finishingSource : damageSources().mobAttack(this));
        }
    }

    private void sendMeshCue(ServerLevel server, Vec3 point, float scale, int type) {
        AliceVfxPacket packet = new AliceVfxPacket(type, point.x, point.y, point.z,
                point.x, point.y, point.z, scale, 0.0F, server.getRandom().nextInt());
        NetworkHandler.sendVfx(server, point, 160.0D, packet);
    }

    private void updateSegmentedBossBar() {
        if (!(level() instanceof ServerLevel server)) return;
        int gauges = gaugeCount(getHealth());
        if (tickCount % 5 != 0 && gauges == lastDisplayedGauge) return;
        float localGaugeHealth = gauges <= 0 ? 0.0F : getHealth() - (gauges - 1) * HEALTH_PER_GAUGE;
        segmentedBossBar.setProgress(Mth.clamp(localGaugeHealth / HEALTH_PER_GAUGE, 0.0F, 1.0F));
        segmentedBossBar.setColor(GAUGE_COLORS[Math.max(0, Math.min(GAUGE_COLORS.length - 1, 10 - gauges))]);
        segmentedBossBar.setName(Component.translatable("boss.alicemod.alice_boss.title")
                .append(Component.literal("  Lv. ???  ×" + gauges)));

        AABB range = getBoundingBox().inflate(BOSSBAR_RANGE, 64.0D, BOSSBAR_RANGE);
        Set<UUID> nearbyIds = new HashSet<>();
        for (ServerPlayer player : server.getEntitiesOfClass(ServerPlayer.class, range,
                p -> p.isAlive() && !p.isSpectator() && p.distanceToSqr(this) <= BOSSBAR_RANGE * BOSSBAR_RANGE)) {
            nearbyIds.add(player.getUUID());
            segmentedBossBar.addPlayer(player);
        }
        for (ServerPlayer tracked : new ArrayList<>(segmentedBossBar.getPlayers())) {
            if (!nearbyIds.contains(tracked.getUUID())) segmentedBossBar.removePlayer(tracked);
        }
        lastDisplayedGauge = gauges;
    }

    @Override
    public void die(DamageSource source) {
        // Some combat mods call die() directly after bypassing normal damage events.
        // The last ultimate itself clears DATA_ULTIMATE_TICKS before intentionally killing the boss.
        if (!level().isClientSide && isUltimateInvulnerable()) {
            restoreUltimateHealth();
            return;
        }
        if (!level().isClientSide && isAlive()) {
            removeUltimateRailgun();
            spawnAtLocation(AliceMOD.ALICE_AVATAR_KEY.get());
            for (ServerPlayer player : new ArrayList<>(segmentedBossBar.getPlayers())) segmentedBossBar.removePlayer(player);
        }
        super.die(source);
    }

    private void removeUltimateRailgun() {
        if (railgunEntityId < 0) return;
        Entity entity = level().getEntity(railgunEntityId);
        if (entity instanceof AliceUltimateRailgunEntity) entity.discard();
        railgunEntityId = -1;
    }

    @Override
    public void remove(RemovalReason reason) {
        if (!level().isClientSide && isUltimateInvulnerable()
                && (reason == RemovalReason.KILLED || reason == RemovalReason.DISCARDED)) {
            restoreUltimateHealth();
            return;
        }
        removeUltimateRailgun();
        for (ServerPlayer player : new ArrayList<>(segmentedBossBar.getPlayers())) segmentedBossBar.removePlayer(player);
        super.remove(reason);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("AliceBossUltimateTicks", getUltimateTicks());
        tag.putFloat("AliceBossBeamLength", getUltimateBeamLength());
        tag.putInt("AliceBossRailgunId", railgunEntityId);
        tag.putBoolean("AliceBossFinalUltimatePending", finalUltimatePending);
        tag.putFloat("AliceBossUltimateLockedHealth", ultimateLockedHealth);
        tag.putLong("AliceBossExCooldownUntil", bossExCooldownUntilMillis);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        entityData.set(DATA_ULTIMATE_TICKS, Mth.clamp(tag.getInt("AliceBossUltimateTicks"), 0,
                ULTIMATE_CHARGE_TICKS + ULTIMATE_FIRE_TICKS));
        entityData.set(DATA_BEAM_LENGTH, Math.max(0.0F, tag.getFloat("AliceBossBeamLength")));
        railgunEntityId = tag.getInt("AliceBossRailgunId");
        finalUltimatePending = tag.getBoolean("AliceBossFinalUltimatePending");
        ultimateLockedHealth = tag.contains("AliceBossUltimateLockedHealth")
                ? Math.max(0.0F, tag.getFloat("AliceBossUltimateLockedHealth")) : -1.0F;
        if (getUltimateTicks() > 0 && ultimateLockedHealth <= 0.0F) ultimateLockedHealth = getHealth();
        bossExCooldownUntilMillis = Math.max(0L, tag.getLong("AliceBossExCooldownUntil"));
        if (getUltimateTicks() > 0) setNoAi(true);
    }
}
