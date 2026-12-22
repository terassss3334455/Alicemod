package net.teramods.alicemod.network;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.simple.SimpleChannel;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.data.AliceData;
import net.teramods.alicemod.data.AliceStats;
import net.teramods.alicemod.util.AliceService;
import net.teramods.alicemod.util.AliceTransformationService;
import net.teramods.alicemod.uecs.UECS;
import net.teramods.alicemod.sovereign.actor.SovereignPlayerActorRuntime;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Single source of truth for message IDs and directions. IDs are checked before registration. */
public final class NetworkHandler {
    private static final String PROTOCOL = "24";
    private static final int ACTION_ID = 0;
    private static final int STATE_ID = 1;
    private static final int BINAH_MELEE_ID = 2;
    private static final int ALICE_VFX_ID = 3;
    private static final int TRANSFORM_ID = 4;
    private static final int SOVEREIGN_ISOLATION_ID = 5;
    private static final int SOVEREIGN_BLADE_MODE_ID = 6;
    private static final int SOVEREIGN_MODULE_ISOLATION_ID = 7;
    private static final int NAMELESS_PLAYER_ERASURE_ID = 8;
    private static final int TOGGLE_DIVINE_AEGIS_ID = 9;
    private static final int DIVINE_AEGIS_ACTION_ID = 10;
    private static final int DIVINE_AEGIS_STATE_ID = 11;
    private static final int PRINCESS_ARRIVAL_CINEMATIC_ID = 12;
    // Player Actor replication is restored after the cinematic packet; never reuse IDs 0-12.
    private static final int PLAYER_ACTOR_STATE_ID = 13;
    private static final int PLAYER_ACTOR_ATTACK_ID = 14;
    // Same-save integrated-world rebuild request; kept at the retired 1.1.88 slot.
    private static final int SOVEREIGN_HARD_REENTRY_ID = 15;
    // Opens the themed screen first; the hard-reentry packet later commits the unload/reopen.
    private static final int SOVEREIGN_REENTRY_PREPARE_ID = 16;
    private static final int PRINCESS_DEFEAT_CINEMATIC_ID = 17;
    private static final int SOVEREIGN_AEGIS_GAUGE_ID = 18;
    private static final int SOVEREIGN_ENTITY_REMOVAL_ID = 19;
    private static final int SOVEREIGN_BLADE_TRIAL_ATTACK_ID = 20;
    private static final int SOVEREIGN_BLADE_TRIAL_STATE_ID = 21;

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(AliceMOD.MODID, "main"), () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
    private static boolean registered;
    private static boolean vfxFailureLogged;

    private NetworkHandler() {}

    private static void validateIds() {
        int[] ids = { ACTION_ID, STATE_ID, BINAH_MELEE_ID, ALICE_VFX_ID, TRANSFORM_ID,
                SOVEREIGN_ISOLATION_ID, SOVEREIGN_BLADE_MODE_ID, SOVEREIGN_MODULE_ISOLATION_ID,
                NAMELESS_PLAYER_ERASURE_ID, TOGGLE_DIVINE_AEGIS_ID, DIVINE_AEGIS_ACTION_ID,
                DIVINE_AEGIS_STATE_ID, PRINCESS_ARRIVAL_CINEMATIC_ID,
                PLAYER_ACTOR_STATE_ID, PLAYER_ACTOR_ATTACK_ID, SOVEREIGN_HARD_REENTRY_ID,
                SOVEREIGN_REENTRY_PREPARE_ID, PRINCESS_DEFEAT_CINEMATIC_ID, SOVEREIGN_AEGIS_GAUGE_ID,
                SOVEREIGN_ENTITY_REMOVAL_ID, SOVEREIGN_BLADE_TRIAL_ATTACK_ID,
                SOVEREIGN_BLADE_TRIAL_STATE_ID };
        java.util.HashSet<Integer> unique = new java.util.HashSet<>();
        for (int id : ids) {
            if (!unique.add(id)) throw new IllegalStateException("Duplicate AliceMOD network message ID: " + id);
        }
    }

    public static void register() {
        if (registered) return;
        validateIds();
        CHANNEL.registerMessage(ACTION_ID, AliceActionPacket.class, AliceActionPacket::encode,
                AliceActionPacket::decode, AliceActionPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(STATE_ID, AliceStatePacket.class, AliceStatePacket::encode,
                AliceStatePacket::decode, AliceStatePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(BINAH_MELEE_ID, BinahMeleePacket.class, BinahMeleePacket::encode,
                BinahMeleePacket::decode, BinahMeleePacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(ALICE_VFX_ID, AliceVfxPacket.class, AliceVfxPacket::encode,
                AliceVfxPacket::decode, AliceVfxPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(TRANSFORM_ID, AliceTransformPacket.class, AliceTransformPacket::encode,
                AliceTransformPacket::decode, AliceTransformPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(SOVEREIGN_ISOLATION_ID, SovereignIsolationPacket.class, SovereignIsolationPacket::encode,
                SovereignIsolationPacket::decode, SovereignIsolationPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(SOVEREIGN_BLADE_MODE_ID, ToggleSovereignBladeModePacket.class,
                ToggleSovereignBladeModePacket::encode, ToggleSovereignBladeModePacket::decode,
                ToggleSovereignBladeModePacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(SOVEREIGN_MODULE_ISOLATION_ID, SovereignModuleIsolationPacket.class,
                SovereignModuleIsolationPacket::encode, SovereignModuleIsolationPacket::decode,
                SovereignModuleIsolationPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(NAMELESS_PLAYER_ERASURE_ID, NamelessPlayerErasurePacket.class,
                NamelessPlayerErasurePacket::encode, NamelessPlayerErasurePacket::decode,
                NamelessPlayerErasurePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(TOGGLE_DIVINE_AEGIS_ID, ToggleDivineAegisPacket.class,
                ToggleDivineAegisPacket::encode, ToggleDivineAegisPacket::decode,
                ToggleDivineAegisPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(DIVINE_AEGIS_ACTION_ID, DivineAegisActionPacket.class,
                DivineAegisActionPacket::encode, DivineAegisActionPacket::decode,
                DivineAegisActionPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(DIVINE_AEGIS_STATE_ID, DivineAegisStatePacket.class,
                DivineAegisStatePacket::encode, DivineAegisStatePacket::decode,
                DivineAegisStatePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(PRINCESS_ARRIVAL_CINEMATIC_ID, PrincessArrivalCinematicPacket.class,
                PrincessArrivalCinematicPacket::encode, PrincessArrivalCinematicPacket::decode,
                PrincessArrivalCinematicPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(PLAYER_ACTOR_STATE_ID, SovereignPlayerActorStatePacket.class,
                SovereignPlayerActorStatePacket::encode, SovereignPlayerActorStatePacket::decode,
                SovereignPlayerActorStatePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(PLAYER_ACTOR_ATTACK_ID, SovereignPlayerActorAttackPacket.class,
                SovereignPlayerActorAttackPacket::encode, SovereignPlayerActorAttackPacket::decode,
                SovereignPlayerActorAttackPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(SOVEREIGN_HARD_REENTRY_ID, SovereignHardReentryPacket.class,
                SovereignHardReentryPacket::encode, SovereignHardReentryPacket::decode,
                SovereignHardReentryPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(SOVEREIGN_REENTRY_PREPARE_ID, SovereignReentryPreparePacket.class,
                SovereignReentryPreparePacket::encode, SovereignReentryPreparePacket::decode,
                SovereignReentryPreparePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(PRINCESS_DEFEAT_CINEMATIC_ID, PrincessDefeatCinematicPacket.class,
                PrincessDefeatCinematicPacket::encode, PrincessDefeatCinematicPacket::decode,
                PrincessDefeatCinematicPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(SOVEREIGN_AEGIS_GAUGE_ID, SovereignAegisGaugePacket.class,
                SovereignAegisGaugePacket::encode, SovereignAegisGaugePacket::decode,
                SovereignAegisGaugePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(SOVEREIGN_ENTITY_REMOVAL_ID, SovereignEntityRemovalPacket.class,
                SovereignEntityRemovalPacket::encode, SovereignEntityRemovalPacket::decode,
                SovereignEntityRemovalPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(SOVEREIGN_BLADE_TRIAL_ATTACK_ID, SovereignBladeTrialAttackPacket.class,
                SovereignBladeTrialAttackPacket::encode, SovereignBladeTrialAttackPacket::decode,
                SovereignBladeTrialAttackPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(SOVEREIGN_BLADE_TRIAL_STATE_ID, SovereignBladeTrialStatePacket.class,
                SovereignBladeTrialStatePacket::encode, SovereignBladeTrialStatePacket::decode,
                SovereignBladeTrialStatePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        registered = true;
    }

    /**
     * A shop/catalog failure must not prevent login or any unrelated player-state synchronization.
     * The safe empty-shop packet is still sent so clients receive progression data normally.
     */
    public static void syncTo(net.minecraft.server.level.ServerPlayer player) {
        if (player == null || !registered) {
            if (!registered) AliceMOD.LOGGER.warn("AliceMOD network is not registered yet; skipping early state synchronization");
            return;
        }
        try {
            AliceStats.Values stats = AliceStats.calculate(player);
            List<ItemStack> shopItems = new ArrayList<>(10);
            int[] shopPrices = new int[10];
            int[] shopStocks = new int[10];
            try {
                List<AliceService.ShopOffer> offers = AliceService.getShopOffers(player);
                int count = Math.min(10, offers.size());
                for (int i = 0; i < count; i++) {
                    AliceService.ShopOffer offer = offers.get(i);
                    if (offer == null || offer.stack() == null || offer.stack().isEmpty()) continue;
                    shopItems.add(offer.stack().copy());
                    int index = shopItems.size() - 1;
                    shopPrices[index] = Math.max(0, Math.min(2_000_000, offer.price()));
                    shopStocks[index] = Math.max(0, Math.min(64, offer.stock()));
                }
            } catch (RuntimeException | LinkageError shopFailure) {
                AliceMOD.LOGGER.error("AliceMOD shop sync failed for {}; sending state without shop offers",
                        player.getGameProfile().getName(), shopFailure);
            }

            sendStatePacket(player, stats, shopItems, shopPrices, shopStocks);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("AliceMOD state synchronization failed for {}; attempting minimal safe packet",
                    player.getGameProfile().getName(), failure);
            try {
                sendStatePacket(player, new AliceStats.Values(21, 5, 6, 230, 2, 85, 170),
                        List.of(), new int[0], new int[0]);
            } catch (RuntimeException | LinkageError finalFailure) {
                AliceMOD.LOGGER.error("AliceMOD could not send even the minimal player-state packet", finalFailure);
            }
        }
    }

    public static boolean isRegistered() { return registered; }

    private static void sendStatePacket(net.minecraft.server.level.ServerPlayer player, AliceStats.Values stats,
                                        List<ItemStack> shopItems, int[] shopPrices, int[] shopStocks) {
        AliceStatePacket packet = new AliceStatePacket(
                AliceData.getDiamonds(player), AliceData.getLevel(player),
                net.teramods.alicemod.config.AliceConfig.MAX_LEVEL.get(), AliceData.getBondLevel(player),
                AliceData.ownsAlice(player), AliceData.getSkill(player, "ex"), AliceData.getSkill(player, "ns"),
                AliceData.getSkill(player, "ps"), AliceData.getSkill(player, "ss"), AliceData.getStarLevel(player),
                stats.health(), stats.attack(), stats.defense(), stats.crit(), stats.critDamage(), stats.range(), stats.dodge(),
                net.teramods.alicemod.config.AliceConfig.GACHA_ALICE_CHANCE.get(),
                List.copyOf(shopItems), shopPrices.clone(), shopStocks.clone());
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    /**
     * VFX cues are cosmetic. A transient channel/codec/linkage failure must never escape
     * an entity tick and crash the integrated or dedicated server.
     */
    public static void sendVfx(net.minecraft.server.level.ServerLevel level,
                               net.minecraft.world.phys.Vec3 audienceCenter, double radius,
                               AliceVfxPacket packet) {
        if (level == null || audienceCenter == null || packet == null || !registered) return;
        UECS.observeNetworkActivity("AliceVfxPacket", "SERVER_TO_CLIENT", level.getGameTime());
        try {
            CHANNEL.send(PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                    audienceCenter.x, audienceCenter.y, audienceCenter.z,
                    Math.max(1.0D, Math.min(256.0D, radius)), level.dimension())), packet);
        } catch (RuntimeException | LinkageError failure) {
            if (!vfxFailureLogged) {
                vfxFailureLogged = true;
                AliceMOD.LOGGER.warn("AliceMOD cosmetic VFX packet could not be sent; server gameplay will continue", failure);
            }
        }
    }


    public static void broadcastSovereignModuleIsolation(String sourceJar, String namespace) {
        if (!registered) return;
        SovereignModuleIsolationPacket packet = new SovereignModuleIsolationPacket(sourceJar, namespace);
        try { CHANNEL.send(PacketDistributor.ALL.noArg(), packet); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Could not broadcast selected-module isolation metadata", failure);
        }
    }

    public static void sendSovereignModuleIsolation(net.minecraft.server.level.ServerPlayer player,
                                                    String sourceJar, String namespace) {
        if (!registered || player == null) return;
        SovereignModuleIsolationPacket packet = new SovereignModuleIsolationPacket(sourceJar, namespace);
        try { CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Could not sync selected-module isolation metadata to {}",
                    player.getUUID(), failure);
        }
    }

    public static void broadcastSovereignIsolation(java.util.UUID targetId, String identityToken,
                                                   String typeId, String className, String namespace, String sourceJar) {
        if (!registered) return;
        SovereignIsolationPacket packet = new SovereignIsolationPacket(targetId == null ? new java.util.UUID(0L, 0L) : targetId,
                identityToken == null ? "" : identityToken, typeId == null ? "" : typeId,
                className == null ? "" : className, namespace == null ? "" : namespace,
                sourceJar == null ? "" : sourceJar);
        try { CHANNEL.send(PacketDistributor.ALL.noArg(), packet); }
        catch (RuntimeException | LinkageError failure) { AliceMOD.LOGGER.warn("Could not broadcast Sovereign isolation metadata", failure); }
    }

    public static void sendSovereignIsolation(net.minecraft.server.level.ServerPlayer player, java.util.UUID targetId,
                                               String identityToken, String typeId, String className, String namespace, String sourceJar) {
        if (!registered || player == null) return;
        SovereignIsolationPacket packet = new SovereignIsolationPacket(targetId == null ? new java.util.UUID(0L, 0L) : targetId,
                identityToken == null ? "" : identityToken, typeId == null ? "" : typeId,
                className == null ? "" : className, namespace == null ? "" : namespace,
                sourceJar == null ? "" : sourceJar);
        try { CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet); }
        catch (RuntimeException | LinkageError failure) { AliceMOD.LOGGER.warn("Could not sync Sovereign isolation metadata to {}", player.getUUID(), failure); }
    }

    public static void sendBinahMelee(int binahEntityId, int partIndex) {
        if (!registered) return;
        try { CHANNEL.sendToServer(new BinahMeleePacket(binahEntityId, partIndex)); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD Binah melee request could not be sent", failure);
        }
    }

    public static void broadcastTransformation(java.util.UUID playerId, boolean active) {
        if (!registered || playerId == null) return;
        try { CHANNEL.send(PacketDistributor.ALL.noArg(), new AliceTransformPacket(playerId, active)); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD transformation visual packet failed for {}", playerId, failure);
        }
    }

    public static void syncTransformationsTo(net.minecraft.server.level.ServerPlayer receiver) {
        if (receiver == null || receiver.getServer() == null || !registered) return;
        try {
            for (net.minecraft.server.level.ServerPlayer online : receiver.getServer().getPlayerList().getPlayers()) {
                if (AliceTransformationService.isTransformed(online)) {
                    CHANNEL.send(PacketDistributor.PLAYER.with(() -> receiver), new AliceTransformPacket(online.getUUID(), true));
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD transformation state sync failed for {}", receiver.getGameProfile().getName(), failure);
        }
    }

    public static boolean sendPrincessArrivalCinematic(net.minecraft.server.level.ServerPlayer player,
                                                          java.util.UUID actorId, long logicalAge) {
        if (!registered || player == null || actorId == null) return false;
        try {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new PrincessArrivalCinematicPacket(actorId, logicalAge));
            return true;
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Could not send Nameless Princess arrival cinematic cue to {}",
                    player.getUUID(), failure);
            return false;
        }
    }


    /**
     * Actor snapshots must reach all clients because Divine Aegis deliberately detaches
     * the player shell from the ordinary entity tracking index. Packet state remains
     * server-authored; the player argument supplies the visual equipment/name snapshot.
     */
    public static void broadcastPlayerActorState(net.minecraft.server.level.ServerPlayer player,
                                                   SovereignPlayerActorRuntime.Snapshot state) {
        if (!registered || player == null || state == null) return;
        try {
            CHANNEL.send(PacketDistributor.ALL.noArg(), SovereignPlayerActorStatePacket.from(state, player));
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.debug("Player Actor state broadcast failed for {}: {}",
                    player.getUUID(), failure.toString());
        }
    }

    /** Send one server-owned Actor snapshot to a newly connected/reinitialized client. */
    public static void sendPlayerActorState(net.minecraft.server.level.ServerPlayer receiver,
                                             SovereignPlayerActorRuntime.Snapshot state) {
        if (!registered || receiver == null || receiver.getServer() == null || state == null) return;
        try {
            net.minecraft.server.level.ServerPlayer source = receiver.getServer().getPlayerList()
                    .getPlayer(state.playerId());
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> receiver),
                    SovereignPlayerActorStatePacket.from(state, source));
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.debug("Player Actor state sync failed for {}: {}",
                    receiver.getUUID(), failure.toString());
        }
    }

    /** Client melee intent only identifies a target; the server packet validates reach, line of sight and target. */
    public static void attackPlayerActor(java.util.UUID targetId) {
        if (!registered || targetId == null) return;
        try {
            CHANNEL.sendToServer(new SovereignPlayerActorAttackPacket(targetId));
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.debug("Actor-backed player attack request failed for {}: {}",
                    targetId, failure.toString());
        }
    }

    public static void toggleDivineAegis() {
        if (!registered) return;
        try { CHANNEL.sendToServer(new ToggleDivineAegisPacket()); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD Divine Aegis toggle could not be sent", failure);
        }
    }

    public static void sendDivineAegisAction(DivineAegisActionPacket.Action action) {
        if (!registered || action == null) return;
        try { CHANNEL.sendToServer(new DivineAegisActionPacket(action)); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD Divine Aegis action {} could not be sent", action, failure);
        }
    }

    public static void broadcastDivineAegisState(java.util.UUID playerId, boolean active, int selectedSkill) {
        if (!registered || playerId == null) return;
        try { CHANNEL.send(PacketDistributor.ALL.noArg(), new DivineAegisStatePacket(playerId, active, selectedSkill)); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD Divine Aegis state packet failed for {}", playerId, failure);
        }
    }

    public static void syncDivineAegisTo(net.minecraft.server.level.ServerPlayer receiver) {
        if (receiver == null || receiver.getServer() == null || !registered) return;
        try {
            for (net.minecraft.server.level.ServerPlayer online : receiver.getServer().getPlayerList().getPlayers()) {
                if (net.teramods.alicemod.sovereign.DivineAegisService.isActive(online)) {
                    CHANNEL.send(PacketDistributor.PLAYER.with(() -> receiver), new DivineAegisStatePacket(
                            online.getUUID(), true, net.teramods.alicemod.sovereign.DivineAegisService.selectedSkill(online)));
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD Divine Aegis state sync failed for {}", receiver.getGameProfile().getName(), failure);
        }
    }


    /** Show the themed overlay immediately while the server finishes delayed attack work. */
    public static boolean prepareIntegratedWorldReentry(net.minecraft.server.level.ServerPlayer player, String saveId,
            net.teramods.alicemod.sovereign.SovereignReentryPresentation presentation) {
        if (!registered || player == null || player.getServer() == null || saveId == null || saveId.isBlank()) return false;
        try {
            var selected = presentation == null
                    ? net.teramods.alicemod.sovereign.SovereignReentryPresentation.GENERIC : presentation;
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new SovereignReentryPreparePacket(saveId, selected.networkId()));
            return true;
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("Could not prepare same-save reconstruction screen for {}", player.getUUID(), failure);
            return false;
        }
    }

    /** Ask the integrated singleplayer host to rebuild the active save without displaying the title screen. */
    public static boolean requestIntegratedWorldReentry(net.minecraft.server.level.ServerPlayer player, String saveId) {
        return requestIntegratedWorldReentry(player, saveId,
                net.teramods.alicemod.sovereign.SovereignReentryPresentation.GENERIC);
    }

    public static boolean requestIntegratedWorldReentry(net.minecraft.server.level.ServerPlayer player, String saveId,
            net.teramods.alicemod.sovereign.SovereignReentryPresentation presentation) {
        if (!registered || player == null || player.getServer() == null || saveId == null || saveId.isBlank()) return false;
        try {
            var selected = presentation == null
                    ? net.teramods.alicemod.sovereign.SovereignReentryPresentation.GENERIC : presentation;
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new SovereignHardReentryPacket(saveId, selected.networkId()));
            return true;
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("Could not request same-save integrated-world rebuild for {}", player.getUUID(), failure);
            return false;
        }
    }

    /** Target-only cue for the independent Princess Actor's successful defeat finale. */
    public static void sendPrincessDefeatCinematic(net.minecraft.server.level.ServerPlayer player,
                                                    java.util.UUID actorId, int durationTicks) {
        if (!registered || player == null || actorId == null) return;
        try {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new PrincessDefeatCinematicPacket(actorId, durationTicks));
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Could not send Nameless Princess defeat cinematic to {}", player.getUUID(), failure);
        }
    }

    /** Server-authoritative chestplate meter state. */
    public static void sendSovereignAegisGauge(net.minecraft.server.level.ServerPlayer player,
                                                int gauge, boolean visible) {
        if (!registered || player == null) return;
        try {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new SovereignAegisGaugePacket(gauge, visible));
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.debug("Could not sync Sovereign Aegis gauge to {}: {}", player.getUUID(), failure.toString());
        }
    }

    public static void sendPrincessPlayerErasure(net.minecraft.server.level.ServerPlayer player,
                                                  java.util.UUID attackId, int durationTicks) {
        if (!registered || player == null || attackId == null) return;
        try {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new NamelessPlayerErasurePacket(attackId, durationTicks));
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Could not send Nameless Princess player-erasure cue to {}",
                    player.getUUID(), failure);
        }
    }

    public static void toggleSovereignBladeMode() {
        if (!registered) return;
        try { CHANNEL.sendToServer(new ToggleSovereignBladeModePacket()); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD Sovereign Blade mode toggle could not be sent", failure);
        }
    }

    /** Client attack-key request for the Sovereign Blade independent trial mode. */
    public static void attackSovereignBladeTrial() {
        if (!registered) return;
        try { CHANNEL.sendToServer(new SovereignBladeTrialAttackPacket()); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.debug("Sovereign Blade independent attack intent could not be sent: {}", failure.toString());
        }
    }

    /** Server-authored health/terminal-state snapshot sent to clients near the target. */
    public static void broadcastSovereignBladeTrialState(net.minecraft.server.level.ServerLevel level,
            double x, double y, double z, int entityId, java.util.UUID targetId, java.util.UUID ownerId,
            String displayName, double hp, double maxHp, int status, int remainingTicks, boolean showBossBar) {
        if (!registered || level == null || targetId == null || ownerId == null) return;
        try {
            SovereignBladeTrialStatePacket packet = new SovereignBladeTrialStatePacket(true,
                    entityId, targetId, ownerId, displayName, hp, maxHp, status, remainingTicks, showBossBar);
            CHANNEL.send(PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                    x, y, z, 128.0D, level.dimension())), packet);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.debug("Sovereign Blade independent state broadcast failed: {}", failure.toString());
        }
    }

    /** Clears only the local sword-owned boss bar for the requesting owner. */
    public static void clearSovereignBladeTrialBossBar(net.minecraft.server.level.ServerPlayer player) {
        if (!registered || player == null) return;
        try {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    SovereignBladeTrialStatePacket.clear(player.getUUID()));
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.debug("Sovereign Blade independent boss-bar clear failed: {}", failure.toString());
        }
    }

    public static void sendToServer(AliceActionPacket.Action action) {
        sendToServer(action, 0);
    }

    public static void sendToServer(AliceActionPacket.Action action, int value) {
        if (!registered || action == null) return;
        try { CHANNEL.sendToServer(new AliceActionPacket(action, value)); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD action packet {} could not be sent", action, failure);
        }
    }
}
