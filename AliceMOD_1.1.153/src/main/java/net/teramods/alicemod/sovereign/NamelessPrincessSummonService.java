package net.teramods.alicemod.sovereign;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AliceMOD-owned ingress for the Nameless Princess Actor manifestation.
 * It is deliberately independent of EntityType spawning, Forge spawn events,
 * spawn eggs and Brigadier's dispatch path. All authoritative checks and the
 * canonical AEGIS/Actor commit remain in NamelessPrincessAuthority.
 *
 * Important: an Actor identity is established before the summon region is ready.
 * A repeated request during that interval reports PREPARING and never treats the
 * mere presence bit as proof that manifestation has completed.
 */
public final class NamelessPrincessSummonService {
    private record RequestStamp(MinecraftServer server, long tick) { }
    private static final Map<UUID, RequestStamp> LAST_REQUEST_TICK = new ConcurrentHashMap<>();
    private static MinecraftServer lastPruneServer;
    private static long lastPruneTick = Long.MIN_VALUE;

    private NamelessPrincessSummonService() { }

    /** Existing command/item API. Returns true only when a new Actor was established. */
    public static boolean request(ServerPlayer player) {
        return "STARTED".equals(requestInternal(player, null, true, null, null));
    }

    /** Region-aware entry for the survival item, whose spawn point is offset from the player. */
    public static String requestAt(ServerPlayer player, Vec3 position, float yaw) {
        if (position == null || !Float.isFinite(yaw)) return "REJECTED";
        return requestInternal(player, null, false, position, yaw);
    }

    /**
     * Independent Companion entry. The Companion packet is not itself authorized to
     * mutate the Actor: this method returns to the same server-side pipeline used by
     * the command and therefore still passes AEGIS and the canonical ingress checks.
     */
    public static String requestFromCompanion(ServerPlayer player, UUID requestId) {
        if (player == null || requestId == null) return "REJECTED";
        SovereignActorIngressGate.CompanionSummonPermit permit =
                SovereignActorIngressGate.openCompanionSummonPermit(player, requestId);
        if (permit == null || !permit.isBoundTo(player, requestId)) {
            if (permit != null) permit.close();
            AliceMOD.LOGGER.warn("[PRINCESS_SUMMON] Companion request rejected before entering the canonical pipeline: player={} request={}",
                    player.getUUID(), requestId);
            return "REJECTED";
        }
        try (permit) {
            return requestInternal(player, requestId, false, null, null);
        }
    }

    /** Read-only status probe used while the Companion watches the summon region. */
    public static String companionStatus(ServerPlayer player, UUID requestId) {
        if (player == null || player.serverLevel() == null || requestId == null || !player.isCreative())
            return "REJECTED";
        MinecraftServer server = player.serverLevel().getServer();
        if (server == null || !server.isSameThread()) return "RETRY";
        return NamelessPrincessAuthority.manifestationState(server).name();
    }

    private static String requestInternal(ServerPlayer player, UUID requestId, boolean commandFeedback,
                                          Vec3 requestedPosition, Float requestedYaw) {
        if (player == null || player.serverLevel() == null) return "RETRY";
        MinecraftServer server = player.serverLevel().getServer();
        if (server == null || !server.isSameThread()) {
            AliceMOD.LOGGER.warn("[PRINCESS_SUMMON] rejected request outside the authoritative server thread");
            return "RETRY";
        }

        if (!player.isCreative()) {
            if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.nameless_creative_only"));
            return "REJECTED";
        }

        // Do this before request coalescing. A previously created Actor can still be
        // in its arrival/region-preparation phase; that is not a completed summon.
        NamelessPrincessAuthority.ManifestationState state =
                NamelessPrincessAuthority.manifestationState(server);
        if (state == NamelessPrincessAuthority.ManifestationState.PREPARING) {
            if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.nameless_region_preparing"));
            AliceMOD.LOGGER.info("[PRINCESS_SUMMON] existing Actor is still preparing its summon region; no duplicate Actor request issued: actorState={}",
                    NamelessWorldEndController.initialRegionStatus(
                            PrincessPresenceSavedData.get(server).actorId()));
            return "PREPARING";
        }
        if (state == NamelessPrincessAuthority.ManifestationState.ACTIVE) {
            if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.nameless_region_ready"));
            return "ACTIVE";
        }
        if (state == NamelessPrincessAuthority.ManifestationState.DEFEATED) {
            if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.nameless_princess_defeated"));
            return "DEFEATED";
        }
        if (state == NamelessPrincessAuthority.ManifestationState.UNKNOWN) return "RETRY";

        long tick = server.getTickCount();
        RequestStamp previous = LAST_REQUEST_TICK.put(player.getUUID(), new RequestStamp(server, tick));
        if (previous != null && previous.server() == server && previous.tick() == tick) {
            // Coalesce commands and Companion retries in the same server tick.
            return "RETRY";
        }
        if (lastPruneServer != server || lastPruneTick == Long.MIN_VALUE || tick - lastPruneTick >= 200L) {
            LAST_REQUEST_TICK.entrySet().removeIf(entry -> entry.getValue().server() != server
                    || tick - entry.getValue().tick() > 1200L);
            lastPruneServer = server;
            lastPruneTick = tick;
        }

        var level = player.serverLevel();
        Vec3 position = requestedPosition == null ? player.position() : requestedPosition;
        float yaw = requestedYaw == null ? player.getYRot() + 180.0F : requestedYaw;
        BlockPos blockPos = BlockPos.containing(position);
        if (blockPos.getY() < level.getMinBuildHeight() || blockPos.getY() >= level.getMaxBuildHeight()) {
            if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.nameless_runtime_failed"));
            AliceMOD.LOGGER.warn("[PRINCESS_SUMMON] player position is outside the dimension build height: player={} pos={}",
                    player.getUUID(), position);
            return "REJECTED";
        }
        if (!level.getWorldBorder().isWithinBounds(blockPos)) {
            if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.princess_summon_outside_border"));
            return "REJECTED";
        }
        if (!level.hasChunkAt(blockPos)) {
            if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.princess_summon_chunk_unloaded"));
            return "RETRY";
        }

        NamelessPrincessAuthority.EstablishResult result = NamelessPrincessAuthority.establishDetailed(
                level, position, yaw, player.getUUID());
        if (!result.succeeded()) {
            String reason = result.failureReason();
            boolean retryable = reason != null && (reason.contains("busy or unavailable")
                    || reason.contains("could not start") || reason.contains("pipeline failed"));
            AliceMOD.LOGGER.warn("[PRINCESS_SUMMON] request failed for player={} dimension={} pos={} request={} reason={}",
                    player.getUUID(), level.dimension().location(), position, requestId, reason);
            if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.nameless_runtime_failed"));
            return retryable ? "RETRY" : "REJECTED";
        }

        NamelessPrincessAuthority.ManifestationState after =
                NamelessPrincessAuthority.manifestationState(server);
        if (result.alreadyPresent()) {
            // Recovery may reveal an existing Actor between the first state probe and
            // the AEGIS transaction. Re-classify it by region progress, never by ID alone.
            if (after == NamelessPrincessAuthority.ManifestationState.PREPARING) {
                if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.nameless_region_preparing"));
                return "PREPARING";
            }
            if (after == NamelessPrincessAuthority.ManifestationState.ACTIVE) {
                if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.nameless_region_ready"));
                return "ACTIVE";
            }
            return after == NamelessPrincessAuthority.ManifestationState.DEFEATED ? "DEFEATED" : "RETRY";
        }

        if (commandFeedback) player.sendSystemMessage(Component.translatable("message.alicemod.nameless_reconstruction_started"));
        AliceMOD.LOGGER.info("[PRINCESS_SUMMON] dedicated AliceMOD ingress committed Actor={} requester={} dimension={} pos={} request={} state={}",
                result.actorId(), player.getUUID(), level.dimension().location(), position, requestId, after);
        return "STARTED";
    }
}
