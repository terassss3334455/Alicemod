package net.teramods.alicemod.entity;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.projectile.ThrowableItemProjectile;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.network.NetworkHooks;
import net.teramods.alicemod.particle.AliceParticleTypes;
import net.teramods.alicemod.particle.AliceVfx;

/** One projectile implementation for normal ranged fire and the visual-only EX core. */
public class AliceEnergyBolt extends ThrowableItemProjectile {
    private static final EntityDataAccessor<Boolean> CINEMATIC = SynchedEntityData.defineId(AliceEnergyBolt.class, EntityDataSerializers.BOOLEAN);
    private final Set<UUID> hitEntities = new HashSet<>();

    public AliceEnergyBolt(EntityType<? extends AliceEnergyBolt> type, Level level) { super(type, level); }
    public AliceEnergyBolt(EntityType<? extends AliceEnergyBolt> type, Level level, LivingEntity owner) { super(type, owner, level); }

    @Override protected float getGravity() { return 0.0F; }

    @Override protected Item getDefaultItem() { return Items.AMETHYST_SHARD; }
    @Override protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(CINEMATIC, false);
    }

    public void setCinematic(boolean value) { entityData.set(CINEMATIC, value); }
    public boolean isCinematic() { return entityData.get(CINEMATIC); }

    @Override public void tick() {
        // Keep the projectile on its launch vector for normal fire and cinematic cores.
        setNoGravity(true);
        super.tick();
        if (level().isClientSide) {
            int count = isCinematic() ? 4 : 2;
            for (int i = 0; i < count; i++) {
                double ox = (random.nextDouble() - .5) * (isCinematic() ? .44 : .18);
                double oy = (random.nextDouble() - .5) * (isCinematic() ? .44 : .18);
                double oz = (random.nextDouble() - .5) * (isCinematic() ? .44 : .18);
                level().addParticle(AliceParticleTypes.BLUE_ARC.get(), getX() + ox, getY() + oy, getZ() + oz, 0, 0, 0);
                if (i % 2 == 0) level().addParticle(AliceParticleTypes.VIOLET_ARC.get(), getX() - ox, getY() - oy, getZ() - oz, 0, 0, 0);
                if (i % 2 == 0) AliceVfx.localShard(level(), new Vec3(getX() + ox, getY() + oy, getZ() + oz), .16f, .055f);
            }
            if (tickCount % 4 == 0) AliceVfx.localFlare(level(), position(), isCinematic() ? .92f : .52f);
        }
        if (tickCount > (isCinematic() ? 80 : 100)) discard();
    }

    @Override protected void onHitEntity(EntityHitResult result) {
        // The bolt handles its own authoritative hit logic. Calling the vanilla
        // implementation also applies the projectile base collision response and
        // can truncate the piercing core after its first entity collision.
        Entity hit = result.getEntity();
        if (level().isClientSide || !hitEntities.add(hit.getUUID())) return;
        if (!(hit instanceof LivingEntity living)) return;
        if (!(getOwner() instanceof AliceEntity alice) || isFriendlyTarget(hit, alice)) return;

        if (!isCinematic()) {
            boolean damaged = alice.safeDamageTarget(living, damageSources().mobAttack(alice), alice.calculateFinalDamage(
                    alice.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE) * 1.35));
            if (damaged) living.knockback(0.55, alice.getX() - living.getX(), alice.getZ() - living.getZ());
        }
        if (level() instanceof ServerLevel server) {
            Vec3 impact = result.getLocation();
            AliceVfx.flare(server, impact, .82f, 0.0f);
            AliceVfx.ring(server, impact, 1.02f, 0.0f);
            AliceVfx.shards(server, impact, 12, .20f, .16f);
        }
        // Entity collisions are pierced. A UUID guard prevents repeat damage while the
        // projectile remains inside a large hitbox; only solid blocks stop its travel.
    }

    @Override protected boolean canHitEntity(Entity entity) {
        return !hitEntities.contains(entity.getUUID()) && super.canHitEntity(entity);
    }

    private static boolean isFriendlyTarget(Entity target, AliceEntity alice) {
        if (target == alice || target instanceof Player || target == alice.getOwner()) return true;
        if (target.isAlliedTo(alice)) return true;
        if (alice.getOwner() instanceof Player owner && target instanceof TamableAnimal tame && tame.isOwnedBy(owner)) return true;
        return target instanceof AliceEntity other && other.getOwnerUUID() != null
                && alice.getOwnerUUID() != null && other.getOwnerUUID().equals(alice.getOwnerUUID());
    }

    @Override protected void onHit(HitResult result) {
        super.onHit(result);
        if (!level().isClientSide && result.getType() == HitResult.Type.BLOCK) discard();
    }

    @Override public Packet<ClientGamePacketListener> getAddEntityPacket() { return NetworkHooks.getEntitySpawningPacket(this); }
}
