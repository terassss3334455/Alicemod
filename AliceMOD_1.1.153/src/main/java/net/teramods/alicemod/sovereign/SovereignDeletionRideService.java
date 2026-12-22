package net.teramods.alicemod.sovereign;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

import java.util.UUID;

/** Temporarily disabled Delete-ride experiment. Kept as a no-op compatibility shell. */
@Deprecated
public final class SovereignDeletionRideService {
    private SovereignDeletionRideService() { }

    public static boolean beginFromLook(ServerLevel level, Entity owner) { return false; }
    public static boolean begin(ServerLevel level, Entity owner, Entity target) { return false; }
    public static boolean ensureMounted(MinecraftServer server, UUID ownerId) { return false; }
}
