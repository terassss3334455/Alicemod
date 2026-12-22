package net.teramods.alicemod.mixin;

import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only access to the live MinecraftServer save session. */
@Mixin(value = net.minecraft.server.MinecraftServer.class, remap = true)
public interface SovereignMinecraftServerStorageAccessor {
    @Accessor(value = "storageSource", remap = true)
    LevelStorageSource.LevelStorageAccess alicemod$getStorageSource();
}
