package net.teramods.alicemod.data;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.config.AliceConfig;

/** Shared server-side source of truth for Alice's level and bond-derived statistics. */
public final class AliceStats {
    private static final double[] PASSIVE_PERCENT = {0, .14, .147, .154, .182, .189, .196, .224, .231, .238, .266};
    private static final double[] PASSIVE_FLAT = {0, 506, 531, 556, 657, 683, 708, 809, 834, 859, 960};
    private AliceStats() {}

    public record Values(double health, double attack, double defense, double crit, double critDamage, double range, double dodge) {}

    public static Values calculate(Player owner) {
        int level = AliceData.getLevel(owner);
        int max = AliceConfig.MAX_LEVEL.get();
        double t = max <= 1 ? 0.0 : Mth.clamp((level - 1.0) / (max - 1.0), 0.0, 1.0);
        double growth = AliceConfig.LEVEL_GROWTH_MULTIPLIER.get();
        double hp = 21.0 + (318.0 - 21.0) * t * growth;
        double attack = 5.0 + (103.0 - 5.0) * t * growth;
        double defense = 6.0 + (37.0 - 6.0) * t * growth;
        int passive = Mth.clamp(AliceData.getSkill(owner, "ps"), 1, 10);
        // The supplied passive flat bonuses are applied as literal attack-attribute points.
        // This is intentionally not clamped to vanilla combat-stat ranges.
        attack = attack * (1.0 + PASSIVE_PERCENT[passive]) + PASSIVE_FLAT[passive];
        int bond = AliceData.getBondLevel(owner);
        double star = 1.0 + (AliceData.getStarLevel(owner) - 1) * 0.025;
        double bondBonus = 1.0 + Math.min(0.20, (bond - 1) * 0.002);
        double multiplier = star * bondBonus;
        return new Values(hp * multiplier, attack * multiplier, defense * multiplier,
                230.0, 2.0, 85.0, 170.0);
    }
}
