package net.teramods.alicemod.companion.network;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.teramods.alicemod.companion.AliceModCompanionMod;
import net.teramods.alicemod.companion.CompanionRuntimeGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;
import java.util.function.Supplier;

/** A distinct in-process packet path owned by the Companion Forge MOD. */
public final class CompanionGuardianNetwork {
    private static final Logger LOGGER = LoggerFactory.getLogger("AliceMOD-Companion");
    private static final String PROTOCOL = "1";
    private static final int REQUEST_ID = 0;
    private static final int RESPONSE_ID = 1;

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(AliceModCompanionMod.MODID, "princess_guardian"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
    private static volatile boolean registered;
    private static volatile boolean mainIngressEnabled;
    private static final long MIN_REQUEST_INTERVAL_TICKS = 10L;
    private static final Map<UUID, RequestWindow> REQUEST_WINDOWS = new ConcurrentHashMap<>();
    private static long lastRequestWindowPruneTick = Long.MIN_VALUE;

    private record RequestWindow(net.minecraft.server.MinecraftServer server, long tick, UUID requestId) { }

    private CompanionGuardianNetwork() { }

    /** Enabled only after the main MOD confirms this exact Companion CodeSource. */
    public static void enableMainIngress() {
        if (!CompanionRuntimeGuard.isDirectCaller(AliceModCompanionMod.class.getName())) return;
        mainIngressEnabled = true;
    }

    public static void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            if (registered || !mainIngressEnabled) return;
            CHANNEL.registerMessage(REQUEST_ID, GuardianRequestPacket.class,
                    GuardianRequestPacket::encode, GuardianRequestPacket::decode,
                    GuardianRequestPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
            CHANNEL.registerMessage(RESPONSE_ID, GuardianResponsePacket.class,
                    GuardianResponsePacket::encode, GuardianResponsePacket::decode,
                    GuardianResponsePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
            registered = true;
            LOGGER.info("[PRINCESS_GUARDIAN] independent request/acknowledgement channel registered");
        });
    }

    public static void sendEnsure(UUID requestId) {
        if (!CompanionRuntimeGuard.isDirectCaller(
                "net.teramods.alicemod.companion.client.CompanionClientEvents")) return;
        send(requestId, false);
    }

    public static void sendStatusQuery(UUID requestId) {
        if (!CompanionRuntimeGuard.isDirectCaller(
                "net.teramods.alicemod.companion.client.CompanionClientEvents")) return;
        send(requestId, true);
    }

    private static void send(UUID requestId, boolean queryOnly) {
        if (!registered || !mainIngressEnabled) throw new IllegalStateException("Companion guardian channel is not authorized by main AliceMOD");
        CHANNEL.sendToServer(new GuardianRequestPacket(requestId, queryOnly));
    }

    private static void handleRequest(ServerPlayer player, UUID requestId, boolean queryOnly) {
        if (player == null || requestId == null) return;
        String status;
        if (!mainIngressEnabled || player.getServer() == null || !player.getServer().isSameThread()) {
            status = "RETRY";
        } else if (!acceptRequestWindow(player, requestId)) {
            status = "RETRY";
            LOGGER.warn("[PRINCESS_GUARDIAN] rate-limited duplicate/rapid request: player={} request={} queryOnly={}",
                    player.getUUID(), requestId, queryOnly);
        } else {
            try {
                // Keep the Companion build independent from AliceMOD's compile output. The
                // reflection bridge calls a narrow public API on the main mod; that API still
                // executes NamelessPrincessSummonService -> AEGIS -> NamelessPrincessAuthority.
                Class<?> service = Class.forName(
                        "net.teramods.alicemod.sovereign.NamelessPrincessSummonService", true,
                        CompanionGuardianNetwork.class.getClassLoader());
                String methodName = queryOnly ? "companionStatus" : "requestFromCompanion";
                Method method = service.getMethod(methodName, ServerPlayer.class, UUID.class);
                Object returned = method.invoke(null, player, requestId);
                status = returned instanceof String text ? text : "RETRY";
            } catch (Throwable failure) {
                status = "RETRY";
                LOGGER.error("[PRINCESS_GUARDIAN] main AliceMOD summon bridge was unavailable; request will be retried", failure);
            }
        }
        LOGGER.info("[PRINCESS_GUARDIAN] {} request acknowledged: player={} request={} status={}",
                queryOnly ? "status" : "ensure", player.getUUID(), requestId, status);
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new GuardianResponsePacket(requestId, status));
    }

    /**
     * Server-thread-only request flood/replay guard. Companion retries are spaced by
     * 40 ticks and status probes by 100 ticks, so a 10-tick minimum preserves normal
     * recovery while preventing packet bursts from repeatedly entering main-MOD logic.
     */
    private static boolean acceptRequestWindow(ServerPlayer player, UUID requestId) {
        var server = player.getServer();
        if (server == null || !server.isSameThread()) return false;
        long tick = server.getTickCount();
        RequestWindow previous = REQUEST_WINDOWS.get(player.getUUID());
        if (previous != null && previous.server() == server
                && tick >= previous.tick() && tick - previous.tick() < MIN_REQUEST_INTERVAL_TICKS) {
            return false;
        }
        REQUEST_WINDOWS.put(player.getUUID(), new RequestWindow(server, tick, requestId));
        if (lastRequestWindowPruneTick == Long.MIN_VALUE || tick - lastRequestWindowPruneTick >= 200L
                || REQUEST_WINDOWS.size() > 4096) {
            REQUEST_WINDOWS.entrySet().removeIf(entry -> entry.getValue().server() != server
                    || tick < entry.getValue().tick() || tick - entry.getValue().tick() > 1200L);
            lastRequestWindowPruneTick = tick;
        }
        return true;
    }

    public static final class GuardianRequestPacket {
        private final UUID requestId;
        private final boolean queryOnly;

        public GuardianRequestPacket(UUID requestId, boolean queryOnly) {
            this.requestId = requestId;
            this.queryOnly = queryOnly;
        }

        public static void encode(GuardianRequestPacket packet, net.minecraft.network.FriendlyByteBuf buffer) {
            buffer.writeUUID(packet.requestId);
            buffer.writeBoolean(packet.queryOnly);
        }

        public static GuardianRequestPacket decode(net.minecraft.network.FriendlyByteBuf buffer) {
            return new GuardianRequestPacket(buffer.readUUID(), buffer.readBoolean());
        }

        public static void handle(GuardianRequestPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.enqueueWork(() -> handleRequest(context.getSender(), packet.requestId, packet.queryOnly));
            context.setPacketHandled(true);
        }
    }

    public static final class GuardianResponsePacket {
        private final UUID requestId;
        private final String status;

        public GuardianResponsePacket(UUID requestId, String status) {
            this.requestId = requestId;
            this.status = status == null ? "RETRY" : status;
        }

        public static void encode(GuardianResponsePacket packet, net.minecraft.network.FriendlyByteBuf buffer) {
            buffer.writeUUID(packet.requestId);
            buffer.writeUtf(packet.status, 32);
        }

        public static GuardianResponsePacket decode(net.minecraft.network.FriendlyByteBuf buffer) {
            return new GuardianResponsePacket(buffer.readUUID(), buffer.readUtf(32));
        }

        public static void handle(GuardianResponsePacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.enqueueWork(() -> net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                    net.minecraftforge.api.distmarker.Dist.CLIENT,
                    () -> () -> deliverResponse(packet.requestId, packet.status)));
            context.setPacketHandled(true);
        }
    }

    /** Private response dispatcher opens the short-lived capability consumed by client UI. */
    private static void deliverResponse(UUID requestId, String status) {
        CompanionRuntimeGuard.ResponsePermit permit = CompanionRuntimeGuard.openResponsePermit(requestId);
        if (permit == null) return;
        try (permit) {
            net.teramods.alicemod.companion.client.CompanionClientEvents.acceptResponse(requestId, status);
        }
    }

    @SubscribeEvent
    public static void onDummyEvent(net.minecraftforge.event.TickEvent.ServerTickEvent event) {
        // Intentionally no world mutation or background polling here. Requests and
        // status queries are handled on the authoritative server thread via enqueueWork.
    }
}
