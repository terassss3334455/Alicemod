package net.teramods.alicemod.blockentity;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.world.level.block.state.BlockState;
import net.teramods.alicemod.AliceMOD;

import java.util.UUID;

/** Persistent owner-bound identity for the memorial block. */
public final class AliceGraveBlockEntity extends BlockEntity {
    private UUID ownerId;
    private UUID graveId;

    public AliceGraveBlockEntity(BlockPos pos, BlockState state) {
        super(AliceMOD.GRAVE_BLOCK_ENTITY.get(), pos, state);
    }

    public void setMemorial(UUID owner, UUID grave) {
        this.ownerId = owner;
        this.graveId = grave;
        setChanged();
    }

    public UUID getOwnerId() { return ownerId; }
    public UUID getGraveId() { return graveId; }

    @Override public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Override public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (ownerId != null) tag.putUUID("Owner", ownerId);
        if (graveId != null) tag.putUUID("Grave", graveId);
    }

    @Override public void load(CompoundTag tag) {
        super.load(tag);
        ownerId = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        graveId = tag.hasUUID("Grave") ? tag.getUUID("Grave") : null;
    }
}
