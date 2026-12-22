package net.teramods.alicemod.sovereign;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.item.NamelessAegisChestplate;
import net.teramods.alicemod.network.NetworkHandler;

/**
 * Server-authoritative absorption gauge for the rebuilt sovereign cuirass.
 * It deliberately does not grant general invulnerability: only Princess attack
 * entry points call absorbPrincessHit, while every other damage path is untouched.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignAegisGaugeService {
    public static final int MAX_GAUGE = 1_000;
    private static final String GAUGE_TAG = "AliceMOD.SovereignAegisGauge";
    private static final String LAST_HIT_TAG = "AliceMOD.SovereignAegisLastPrincessHit";
    // A short quiet window makes dodging meaningful; after it, the meter refills quickly.
    private static final int RECHARGE_PER_TICK = 55;
    private static final int RECHARGE_DELAY_TICKS = 30;
    private static final int HIT_COOLDOWN_TICKS = 5;
    private static volatile String lastShieldOutcome = "idle";
    private static volatile int lastObservedGauge = MAX_GAUGE;

    private SovereignAegisGaugeService() { }

    public static String statusLine() {
        return "Princess hit shield=" + lastShieldOutcome + ", lastGauge=" + lastObservedGauge;
    }

    public static boolean isEligibleWearer(Player player) {
        return player != null && !player.isCreative() && !player.isSpectator()
                && NamelessAegisChestplate.protects(player);
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        boolean eligible = isEligibleWearer(player);
        var persistent = player.getPersistentData();
        int gauge = persistent.contains(GAUGE_TAG) ? clamp(persistent.getInt(GAUGE_TAG), 0, MAX_GAUGE) : MAX_GAUGE;
        int before = gauge;
        long gameTime = player.serverLevel().getGameTime();
        long lastHit = persistent.getLong(LAST_HIT_TAG);
        boolean visible = false;
        boolean princessEncounterActive = false;
        if (eligible) {
            try {
                PrincessPresenceSavedData boss = PrincessPresenceSavedData.get(player.serverLevel().getServer());
                if (boss.isPresent() && !boss.isDefeated()
                        && player.serverLevel().dimension().location().toString().equals(boss.dimension())) {
                    princessEncounterActive = true;
                    double dx = player.getX() - boss.x();
                    double dy = player.getY() - boss.y();
                    double dz = player.getZ() - boss.z();
                    visible = dx * dx + dy * dy + dz * dz <= 256.0D * 256.0D;
                }
            } catch (RuntimeException ignored) {
                visible = false;
                princessEncounterActive = false;
            }
        }

        boolean rechargeReady = lastHit <= 0L || gameTime - lastHit >= RECHARGE_DELAY_TICKS;
        // A finite Princess-hit shield must not refill while the Princess is present
        // in the same dimension. Previously a long boss cooldown outlasted the short
        // recharge delay, causing the meter to refill before every hit indefinitely.
        if (eligible && !princessEncounterActive && rechargeReady && gauge < MAX_GAUGE) {
            gauge = Math.min(MAX_GAUGE, gauge + RECHARGE_PER_TICK);
            persistent.putInt(GAUGE_TAG, gauge);
        }

        if ((gameTime % 5L) == 0L || before != gauge || persistent.getBoolean("AliceMOD.SovereignAegisGaugeVisible") != visible) {
            persistent.putBoolean("AliceMOD.SovereignAegisGaugeVisible", visible);
            NetworkHandler.sendSovereignAegisGauge(player, gauge, visible);
        }
    }

    /**
     * Absorbs one Princess hit only when the full hit load is available.
     * If it would break the gauge, false is returned so the existing player-erasure
     * route handles that same attack.
     */
    public static boolean absorbPrincessHit(ServerPlayer player, int gaugeCost) {
        if (!isEligibleWearer(player)) {
            lastShieldOutcome = "not-eligible";
            return false;
        }
        long now = player.serverLevel().getGameTime();
        var persistent = player.getPersistentData();
        int gauge = persistent.contains(GAUGE_TAG)
                ? clamp(persistent.getInt(GAUGE_TAG), 0, MAX_GAUGE) : MAX_GAUGE;
        // Once fully depleted, the next Princess impact is allowed to continue through
        // the normal erasure route. A short hit debounce does not create permanent immunity.
        lastObservedGauge = gauge;
        if (gauge <= 0) {
            lastShieldOutcome = "depleted-pass-through";
            return false;
        }
        long lastHit = persistent.getLong(LAST_HIT_TAG);
        if (lastHit > 0L && now - lastHit < HIT_COOLDOWN_TICKS) {
            lastShieldOutcome = "hit-debounce-absorbed";
            return true;
        }
        persistent.putLong(LAST_HIT_TAG, now);

        int cost = clamp(gaugeCost, 1, MAX_GAUGE);
        // A hit is fully guarded only when the complete load can be paid.
        // If the gauge would break, empty it and pass this same impact through to
        // NamelessPlayerErasureService. This prevents rapid regeneration from
        // turning a broken gauge into permanent partial immunity.
        if (gauge < cost) {
            persistent.putInt(GAUGE_TAG, 0);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SHIELD_BREAK,
                    SoundSource.PLAYERS, 0.95F, 0.52F);
            var breakPos = player.position().add(0.0D, player.getBbHeight() * 0.56D, 0.0D);
            player.serverLevel().sendParticles(ParticleTypes.END_ROD,
                    breakPos.x, breakPos.y, breakPos.z, 28,
                    0.48D, 0.56D, 0.48D, 0.065D);
            NetworkHandler.sendSovereignAegisGauge(player, 0, true);
            lastObservedGauge = 0;
            lastShieldOutcome = "gauge-broken-pass-through";
            return false;
        }

        gauge -= cost;
        persistent.putInt(GAUGE_TAG, gauge);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SHIELD_BLOCK,
                SoundSource.PLAYERS, 0.55F, 0.78F);
        var pos = player.position().add(0.0D, player.getBbHeight() * 0.56D, 0.0D);
        player.serverLevel().sendParticles(ParticleTypes.END_ROD, pos.x, pos.y, pos.z,
                12, 0.34D, 0.42D, 0.34D, 0.045D);
        NetworkHandler.sendSovereignAegisGauge(player, gauge, true);
        lastObservedGauge = gauge;
        lastShieldOutcome = "absorbed";
        return true;
    }

    public static int getGauge(ServerPlayer player) {
        if (player == null) return 0;
        return clamp(player.getPersistentData().getInt(GAUGE_TAG), 0, MAX_GAUGE);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
