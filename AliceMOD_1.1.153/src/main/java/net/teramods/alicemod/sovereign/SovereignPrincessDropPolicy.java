package net.teramods.alicemod.sovereign;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.damagesource.DamageSource;
import net.teramods.alicemod.entity.NamelessPrincessEntity;
import net.teramods.alicemod.entity.PrincessBlockShardEntity;
import net.teramods.alicemod.entity.ReconstructedKinEntity;
import net.teramods.alicemod.util.PrincessProjectileEntity;

/**
 * Marks non-player victims of the Nameless Princess so their normal death-loot and
 * experience generation are skipped. This marker is intentionally not applied by
 * the Sovereign swords: player-caused erasure keeps its existing loot behaviour.
 */
public final class SovereignPrincessDropPolicy {
    public static final String NO_DROPS_TAG = "AliceMOD.PrincessNoDrops";

    private SovereignPrincessDropPolicy() { }

    /** Mark an exact non-player victim once a Princess-owned attack has claimed it for erasure. */
    public static void markVictim(Entity target) {
        if (target == null || target instanceof Player || target.level().isClientSide) return;
        try { target.getPersistentData().putBoolean(NO_DROPS_TAG, true); }
        catch (Throwable ignored) { }
    }

    public static boolean suppressesDrops(Entity target) {
        if (target == null || target instanceof Player || target.level().isClientSide) return false;
        try { return target.getPersistentData().getBoolean(NO_DROPS_TAG); }
        catch (Throwable ignored) { return false; }
    }

    public static boolean suppressesDrops(LivingEntity target) {
        return suppressesDrops((Entity) target);
    }

    /** Mark direct vanilla deaths caused by the Princess, her projectile, or her owned kin. */
    public static void markVictimIfPrincessKilled(LivingEntity victim, DamageSource source) {
        if (victim == null || victim instanceof Player || source == null) return;
        if (isPrincessOwned(source.getEntity()) || isPrincessOwned(source.getDirectEntity())) {
            markVictim(victim);
        }
    }

    private static boolean isPrincessOwned(Entity attacker) {
        if (attacker == null) return false;
        if (attacker instanceof NamelessPrincessEntity
                || attacker instanceof PrincessProjectileEntity
                || attacker instanceof PrincessBlockShardEntity) return true;
        return attacker instanceof ReconstructedKinEntity kin && kin.getPrincessUuid() != null;
    }

    /** Spawn eggs create a fresh individual and must not inherit the previous victim's policy. */
    public static void clearMarker(Entity entity) {
        if (entity == null) return;
        try { entity.getPersistentData().remove(NO_DROPS_TAG); }
        catch (Throwable ignored) { }
    }
}
