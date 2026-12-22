package net.teramods.alicemod.uecs.adapter;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.registries.ForgeRegistries;
import net.teramods.alicemod.uecs.PresenceAdapter;
import net.teramods.alicemod.uecs.model.PresenceKey;
import net.teramods.alicemod.uecs.model.PresenceKind;
import net.teramods.alicemod.uecs.model.PresenceObservation;
import net.teramods.alicemod.uecs.model.PresenceState;

import java.util.EnumSet;
import java.util.Map;

public final class BlockEntityPresenceAdapter implements PresenceAdapter<BlockEntity> {
    @Override public PresenceKind kind() { return PresenceKind.BLOCK_ENTITY; }
    @Override public boolean supports(Object subject) { return subject instanceof BlockEntity; }

    @Override
    public PresenceObservation observe(BlockEntity blockEntity, long serverTick) {
        ResourceLocation registry = ForgeRegistries.BLOCK_ENTITY_TYPES.getKey(blockEntity.getType());
        String registryId = registry == null ? "unknown" : registry.toString();
        String dimension = blockEntity.getLevel() == null ? "unknown"
                : blockEntity.getLevel().dimension().location().toString();
        String side = blockEntity.getLevel() == null ? "unknown"
                : (blockEntity.getLevel().isClientSide ? "client" : "server");
        BlockPos pos = blockEntity.getBlockPos();
        String id = side + ":" + dimension + ":" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
        String loader = blockEntity.getClass().getClassLoader() == null ? "<bootstrap>"
                : blockEntity.getClass().getClassLoader().getClass().getName();
        return new PresenceObservation(new PresenceKey(PresenceKind.BLOCK_ENTITY, id),
                blockEntity.getClass().getName(), loader,
                registry == null ? "unknown" : registry.getNamespace(), registryId, dimension,
                null, -1, EnumSet.of(PresenceState.REGISTERED, PresenceState.ACTIVE),
                Map.of("x", Integer.toString(pos.getX()), "y", Integer.toString(pos.getY()),
                        "z", Integer.toString(pos.getZ()),
                        "classLoaderIdentity", Integer.toHexString(System.identityHashCode(blockEntity.getClass().getClassLoader())),
                        "moduleName", blockEntity.getClass().getModule().getName() == null ? "unnamed" : blockEntity.getClass().getModule().getName()), serverTick);
    }
}
