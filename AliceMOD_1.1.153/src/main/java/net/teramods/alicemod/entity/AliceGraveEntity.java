package net.teramods.alicemod.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.util.AliceServiceBridge;

import java.util.UUID;

public class AliceGraveEntity extends Entity {
    private static final EntityDataAccessor<String> OWNER = SynchedEntityData.defineId(AliceGraveEntity.class, EntityDataSerializers.STRING);
    public AliceGraveEntity(EntityType<? extends AliceGraveEntity> type, Level level) { super(type, level); noPhysics = true; }
    public void setOwnerId(UUID uuid) { entityData.set(OWNER, uuid.toString()); }
    public UUID getOwnerId() { try { return UUID.fromString(entityData.get(OWNER)); } catch (Exception ignored) { return null; } }
    @Override protected void defineSynchedData() { entityData.define(OWNER, ""); }
    @Override public void tick() { super.tick(); setDeltaMovement(Vec3.ZERO); }
    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        if (held.is(AliceMOD.TABLET.get()) && getOwnerId() != null && getOwnerId().equals(player.getUUID())) {
            if (!level().isClientSide) AliceServiceBridge.recoverGrave(player, this);
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        return InteractionResult.PASS;
    }
    @Override protected void readAdditionalSaveData(CompoundTag tag) { entityData.set(OWNER, tag.getString("Owner")); }
    @Override protected void addAdditionalSaveData(CompoundTag tag) { tag.putString("Owner", entityData.get(OWNER)); }
    @Override public Packet<ClientGamePacketListener> getAddEntityPacket() { return NetworkHooks.getEntitySpawningPacket(this); }
}
