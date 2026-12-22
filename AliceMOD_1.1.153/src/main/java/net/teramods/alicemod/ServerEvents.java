package net.teramods.alicemod;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.config.AliceAttributes;
import net.teramods.alicemod.config.AliceConfig;
import net.teramods.alicemod.data.AliceData;
import net.teramods.alicemod.data.AliceServerData;
import net.teramods.alicemod.entity.AliceEntity;
import net.teramods.alicemod.entity.AliceBossEntity;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.util.AliceService;
import net.teramods.alicemod.util.AliceTransformationService;
import net.teramods.alicemod.sovereign.DivineAegisService;
import net.teramods.alicemod.sovereign.SovereignPlayerActorService;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;
import yesman.epicfight.world.damagesource.StunType;

@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ServerEvents {
    private static boolean epicFightCompatibilityWarningLogged;
    private ServerEvents() {}


    @SubscribeEvent public static void keepBossInvulnerableDuringUltimate(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof AliceBossEntity boss) || !boss.isUltimateInvulnerable()) return;
        boss.restoreUltimateHealth();
        event.setCanceled(true);
    }

    @SubscribeEvent public static void preventBossDeathDuringUltimate(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof AliceBossEntity boss) || !boss.isUltimateInvulnerable()) return;
        boss.restoreUltimateHealth();
        event.setCanceled(true);
    }

    /** Final Forge damage hook: cancels attacks that a compatibility mod allowed past earlier gates. */
    @SubscribeEvent public static void preventBossFinalDamageDuringUltimate(LivingDamageEvent event) {
        if (!(event.getEntity() instanceof AliceBossEntity boss) || !boss.isUltimateInvulnerable()) return;
        boss.restoreUltimateHealth();
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void tickDivineAegis(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        DivineAegisService.tick(player);
    }

    @SubscribeEvent public static void onSovereignActorServerStopped(ServerStoppedEvent event) {
        SovereignPlayerActorService.onServerStopped(event.getServer());
    }

    /** Actor updates are driven by the connection roster, not the world EntityTickList. */
    @SubscribeEvent public static void tickSovereignPlayerActors(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && event.getServer() != null)
            SovereignPlayerActorService.tickAll(event.getServer());
    }

    /** Divine form is invulnerable through the normal Forge damage/death event chain as well as Entity guards. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void denyDivineAegisDamage(LivingHurtEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && DivineAegisService.isActive(player)) {
            event.setAmount(0.0F);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void denyDivineAegisFinalDamage(LivingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && DivineAegisService.isActive(player)) {
            event.setAmount(0.0F);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void denyDivineAegisDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && DivineAegisService.isActive(player)) {
            if (!player.isAlive()) player.revive();
            if (player.getHealth() <= 0.0F) player.setHealth(Math.max(1.0F, player.getMaxHealth()));
            event.setCanceled(true);
        }
    }

    @SubscribeEvent public static void resizeTransformedPlayer(EntityEvent.Size event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide || !player.isAddedToWorld()
                || !AliceTransformationService.isTransformed(player)) return;
        boolean crouching = event.getPose() == Pose.CROUCHING;
        // The player's real collision box and eye-height change; the visual controller is non-physical.
        event.setNewSize(EntityDimensions.scalable(0.62F, crouching ? 1.50F : 1.82F), false);
        event.setNewEyeHeight(crouching ? 1.28F : 1.56F);
    }

    @SubscribeEvent public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        long loginStarted = System.nanoTime();
        AliceMOD.LOGGER.info("[AliceMOD LoginTrace] login event entered player={}", player.getGameProfile().getName());

        // Each optional subsystem is isolated so a bad third-party item or saved record cannot abort login.
        long stage = loginStageBegin(player, "first-tablet");
        try {
            if (!AliceData.hasReceivedTablet(player)) {
                ItemStack tablet = new ItemStack(AliceMOD.TABLET.get());
                if (!player.getInventory().add(tablet)) player.drop(tablet, false);
                AliceData.setReceivedTablet(player);
                player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.alicemod.first_tablet"));
            }
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("AliceMOD first-login tablet delivery failed for {}; login continues",
                    player.getGameProfile().getName(), failure);
        } finally { loginStageEnd(player, "first-tablet", stage); }

        stage = loginStageBegin(player, "saved-alice-state");
        try {
            AliceServerData.GraveRecord grave = AliceServerData.get(player.getServer()).getGrave(player.getUUID());
            if (grave != null) {
                AliceData.setActiveGrave(player, grave.entityId());
                AliceData.setAliceUuid(player, null);
            }
            if (AliceData.ownsAlice(player)) AliceService.refreshAlice(player);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("AliceMOD saved companion state restore failed for {}; login continues",
                    player.getGameProfile().getName(), failure);
        } finally { loginStageEnd(player, "saved-alice-state", stage); }

        stage = loginStageBegin(player, "transformation-restore");
        try {
            AliceTransformationService.onLogin(player);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("AliceMOD player-avatar restore failed for {}; reverting safely",
                    player.getGameProfile().getName(), failure);
            try { AliceTransformationService.deactivate(player, false); }
            catch (RuntimeException | LinkageError ignored) { }
        } finally { loginStageEnd(player, "transformation-restore", stage); }

        stage = loginStageBegin(player, "divine-aegis-restore");
        try { DivineAegisService.onLogin(player); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("AliceMOD divine Aegis restore failed for {}; login continues",
                    player.getGameProfile().getName(), failure);
        } finally { loginStageEnd(player, "divine-aegis-restore", stage); }

        stage = loginStageBegin(player, "player-actor-restore");
        try { SovereignPlayerActorService.onLogin(player); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("AliceMOD independent Player Actor restore failed for {}; login continues",
                    player.getGameProfile().getName(), failure);
        } finally { loginStageEnd(player, "player-actor-restore", stage); }

        stage = loginStageBegin(player, "alice-state-sync");
        NetworkHandler.syncTo(player);
        loginStageEnd(player, "alice-state-sync", stage);

        stage = loginStageBegin(player, "transformation-visual-sync");
        try { NetworkHandler.syncTransformationsTo(player); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD transformation visual sync failed for {}", player.getGameProfile().getName(), failure);
        } finally { loginStageEnd(player, "transformation-visual-sync", stage); }

        stage = loginStageBegin(player, "divine-aegis-visual-sync");
        try { NetworkHandler.syncDivineAegisTo(player); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD divine Aegis visual sync failed for {}", player.getGameProfile().getName(), failure);
        } finally { loginStageEnd(player, "divine-aegis-visual-sync", stage); }

        AliceMOD.LOGGER.info("[AliceMOD LoginTrace] login event completed player={} totalMs={}",
                player.getGameProfile().getName(), (System.nanoTime() - loginStarted) / 1_000_000L);
    }

    private static long loginStageBegin(ServerPlayer player, String stage) {
        AliceMOD.LOGGER.info("[AliceMOD LoginTrace] begin player={} stage={}",
                player.getGameProfile().getName(), stage);
        return System.nanoTime();
    }

    private static void loginStageEnd(ServerPlayer player, String stage, long startedNanos) {
        long elapsedMs = Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
        AliceMOD.LOGGER.info("[AliceMOD LoginTrace] end player={} stage={} elapsedMs={}",
                player.getGameProfile().getName(), stage, elapsedMs);
    }

    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        try { SovereignPlayerActorService.onLogout(player); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD independent Player Actor logout checkpoint failed for {}", player.getUUID(), failure);
        }
        try { AliceTransformationService.onLogout(player); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD avatar cleanup failed on logout for {}", player.getGameProfile().getName(), failure);
        }
    }

    @SubscribeEvent public static void onPlayerDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        try { SovereignPlayerActorService.onDimensionChange(player); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD Player Actor dimension transfer checkpoint failed for {}", player.getUUID(), failure);
        }
        if (AliceTransformationService.isTransformed(player)) {
            try { AliceTransformationService.ensureAvatar(player); }
            catch (RuntimeException | LinkageError failure) {
                AliceMOD.LOGGER.error("AliceMOD avatar dimension resync failed for {}", player.getGameProfile().getName(), failure);
            }
        }
        if (DivineAegisService.isActive(player))
            NetworkHandler.broadcastDivineAegisState(player.getUUID(), true, DivineAegisService.selectedSkill(player));
    }

    @SubscribeEvent public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        try { SovereignPlayerActorService.onRespawn(player); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("AliceMOD Player Actor respawn checkpoint failed for {}", player.getUUID(), failure);
        }
    }

    @SubscribeEvent public static void recordPlayerActorAttack(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer player)
            SovereignPlayerActorService.recordAction(player, "ATTACK_ENTITY", event.getTarget().getUUID());
    }

    @SubscribeEvent public static void recordPlayerActorBlockBreak(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player)
            SovereignPlayerActorService.recordAction(player, "BREAK_BLOCK:" + event.getPos().asLong(), null);
    }

    @SubscribeEvent public static void recordPlayerActorBlockUse(PlayerInteractEvent.RightClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player)
            SovereignPlayerActorService.recordAction(player, "USE_BLOCK:" + event.getPos().asLong(), null);
    }

    @SubscribeEvent public static void recordPlayerActorItemUse(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer player)
            SovereignPlayerActorService.recordAction(player, "USE_ITEM:" + event.getHand().name(), null);
    }

    @SubscribeEvent public static void recordPlayerActorEntityUse(PlayerInteractEvent.EntityInteract event) {
        if (event.getEntity() instanceof ServerPlayer player)
            SovereignPlayerActorService.recordAction(player, "INTERACT_ENTITY", event.getTarget().getUUID());
    }

    @SubscribeEvent public static void onPlayerDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (DivineAegisService.isActive(player)) {
            if (!player.isAlive()) player.revive();
            if (player.getHealth() <= 0.0F) player.setHealth(Math.max(1.0F, player.getMaxHealth()));
            event.setCanceled(true);
            return;
        }
        SovereignPlayerActorService.recordAction(player, "DEATH", null);
        try { AliceTransformationService.onDeath(player); }
        catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("AliceMOD avatar cleanup failed on death for {}", player.getGameProfile().getName(), failure);
        }
    }

    @SubscribeEvent public static void onClone(PlayerEvent.Clone event) {
        try {
            var original = event.getOriginal().getPersistentData();
            if (event.isWasDeath()) {
                AliceTransformationService.restoreDeathClone(event.getOriginal(), event.getEntity());
            }
            if (original.contains("AliceMOD", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
                var copy = original.getCompound("AliceMOD").copy();
                if (event.isWasDeath()) {
                    copy.remove("aliceAvatarMode");
                    copy.remove("aliceAvatarOriginalAttributes");
                    copy.remove("aliceAvatarEntity");
                }
                event.getEntity().getPersistentData().put("AliceMOD", copy);
            }
            event.getEntity().refreshDimensions();
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("AliceMOD player data clone failed; the new player remains playable", failure);
        }
    }

    @SubscribeEvent public static void onHurt(LivingHurtEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim instanceof ServerPlayer player) {
            Entity source = event.getSource().getEntity();
            SovereignPlayerActorService.recordAction(player, "RECEIVE_DAMAGE", source == null ? null : source.getUUID());
        }
        Entity actorSource = event.getSource().getEntity();
        if (actorSource instanceof ServerPlayer attacker)
            SovereignPlayerActorService.recordAction(attacker, "DEAL_DAMAGE", victim.getUUID());
        if (victim instanceof AliceBossEntity boss && boss.isUltimateInvulnerable()) {
            boss.restoreUltimateHealth();
            event.setCanceled(true);
            return;
        }
        AliceEntity alice = victim instanceof AliceEntity instance ? instance : null;
        boolean transformedPlayer = victim instanceof ServerPlayer player
                && AliceTransformationService.isTransformed(player);
        if (alice == null && !transformedPlayer) return;
        try {
            if (!Float.isFinite(event.getAmount()) || event.getAmount() <= 0.0F) {
                event.setAmount(0.0F);
                return;
            }
            Entity direct = event.getSource().getDirectEntity();
            Entity attacker = event.getSource().getEntity();
            if (attacker == null) attacker = direct;
            if (direct instanceof Projectile projectile && projectile.getOwner() != null) attacker = projectile.getOwner();

            LivingEntityPatch<?> attackPatch = null;
            // Epic Fight's guard/parry adapter only belongs to Alice entities. A transformed
            // player still receives the Alice defense and dodge values below without relying
            // on a third-party capability lookup for ordinary player damage.
            if (alice != null) {
                try {
                    if (attacker instanceof LivingEntity living)
                        attackPatch = EpicFightCapabilities.getEntityPatch(living, LivingEntityPatch.class);
                } catch (RuntimeException | LinkageError integrationFailure) {
                    if (!epicFightCompatibilityWarningLogged) {
                        epicFightCompatibilityWarningLogged = true;
                        AliceMOD.LOGGER.warn("Epic Fight hit integration is unavailable; Alice's normal defense remains active",
                                integrationFailure);
                    }
                }
            }

            boolean epicFightAttack = attackPatch != null;
            boolean guarded = false;
            if (alice != null) {
                boolean inFront = alice.isThreatInGuardArc(attacker);
                boolean automaticPerfectGuard = false;
                if (epicFightAttack && inFront && attacker instanceof LivingEntity living && !alice.isGuarding()) {
                    automaticPerfectGuard = alice.tryAutomaticEpicFightGuard(living);
                }
                guarded = alice.isGuarding() && inFront;
                if (guarded) {
                    boolean perfect = epicFightAttack && (automaticPerfectGuard || alice.isPerfectGuardWindow());
                    if (perfect) {
                        event.setAmount(0.0F);
                        try { if (attackPatch != null) attackPatch.applyStun(StunType.SHORT, 0.75F); }
                        catch (RuntimeException | LinkageError ignored) { }
                        if (attacker instanceof LivingEntity living) alice.onSuccessfulEpicFightParry(living);
                        return;
                    }
                }
            }

            double defense = victim.getAttributeValue(AliceAttributes.DEFENSE.get());
            if (!Double.isFinite(defense) || defense < 0.0D) defense = 0.0D;
            float defended = (float) (event.getAmount() * (100.0 / (100.0 + defense)));
            if (guarded) defended *= 0.18F;
            event.setAmount(defended);
            if (guarded || defended <= 0.0F) return;

            double dodge = victim.getAttributeValue(AliceAttributes.DODGE.get()) * AliceConfig.DODGE_RATE_PER_POINT.get();
            if (!Double.isFinite(dodge)) dodge = 0.0D;
            dodge = Math.max(0.0D, Math.min(AliceConfig.MAX_DODGE_CHANCE.get(), dodge));
            if (victim.getRandom().nextDouble() < dodge) {
                event.setAmount(0.0F);
                victim.level().playSound(null, victim.getX(), victim.getY(), victim.getZ(),
                        net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                        net.minecraft.sounds.SoundSource.NEUTRAL, .45F, 1.6F);
            }
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("AliceMOD damage integration failed for {}; leaving vanilla damage path intact",
                    victim.getType().toString(), failure);
        }
    }

}
