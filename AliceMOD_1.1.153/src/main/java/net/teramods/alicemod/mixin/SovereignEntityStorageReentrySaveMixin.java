package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.entity.ChunkEntities;
import net.teramods.alicemod.sovereign.SovereignWorldReentryService;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;

/**
 * Replaces only the entity payload entering vanilla EntityStorage during a confirmed
 * same-save reconstruction shutdown. The normal storage writer receives an empty chunk
 * payload, so no entity NBT is serialized; terrain, block entities and playerdata use
 * their separate vanilla save paths and are not modified here.
 */
@Mixin(value = EntityStorage.class, remap = true)
public abstract class SovereignEntityStorageReentrySaveMixin {
    @Shadow @Final private ServerLevel level;

    @ModifyVariable(
            method = "storeEntities(Lnet/minecraft/world/level/entity/ChunkEntities;)V",
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0,
            require = 1)
    private ChunkEntities<Entity> alicemod$replaceOnlyEntityPayloadDuringReentry(
            ChunkEntities<Entity> original) {
        if (original == null || !SovereignWorldReentryService.shouldReplaceEntitySavePayload(level)) {
            return original;
        }
        // Use the world's normal EntityStorage writer with an empty list for this exact chunk.
        // No filesystem APIs, region-file writes, or world/chunk data mutation are performed here.
        return new ChunkEntities<>(original.getPos(), List.of());
    }
}
