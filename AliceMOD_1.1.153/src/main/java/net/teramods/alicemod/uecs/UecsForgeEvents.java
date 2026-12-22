package net.teramods.alicemod.uecs;

import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

/** Event-driven probes only; there is deliberately no per-entity global tick scan. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class UecsForgeEvents {
    private UecsForgeEvents() { }


    @SubscribeEvent
    public static void onServerStarting(ServerStartingEvent event) {
        if (UECS.isEnabled() && event != null) UECS.onServerStarting(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        if (UECS.isEnabled() && event != null) UECS.onServerStarted(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        if (UECS.isEnabled() && event != null) UECS.onServerStopping(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        if (UECS.isEnabled() && event != null) UECS.onServerStoppedCleanly(event.getServer());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!UECS.isEnabled() || event == null || event.getEntity() == null || event.getLevel() == null) return;
        UECS.observeEntity(event.getEntity(), event.getLevel().getGameTime());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (!UECS.isEnabled() || event == null || event.getEntity() == null || event.getLevel() == null) return;
        UECS.entityLeft(event.getEntity(), event.getLevel().isClientSide,
                event.getLevel().dimension().location().toString(), event.getLevel().getGameTime());
    }

    /** Chunk-load discovery is one-shot per load and does not sweep every loaded chunk each tick. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!UECS.isEnabled() || event == null || !(event.getChunk() instanceof LevelChunk chunk)) return;
        for (var blockEntity : chunk.getBlockEntities().values()) {
            long tick = blockEntity.getLevel() == null ? 0L : blockEntity.getLevel().getGameTime();
            UECS.observeBlockEntity(blockEntity, tick);
        }
    }


    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!UECS.isEnabled() || event == null || !(event.getChunk() instanceof LevelChunk chunk)) return;
        for (var blockEntity : chunk.getBlockEntities().values()) {
            long tick = blockEntity.getLevel() == null ? 0L : blockEntity.getLevel().getGameTime();
            UECS.blockEntityLeft(blockEntity, tick);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event != null && event.phase == TickEvent.Phase.END && UECS.isEnabled()) UECS.onServerTick(event.getServer());
    }
}
