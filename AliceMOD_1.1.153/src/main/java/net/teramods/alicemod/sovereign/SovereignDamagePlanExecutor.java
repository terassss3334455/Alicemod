package net.teramods.alicemod.sovereign;

/** Executable result of a validated, immutable Sovereign damage plan. */
public interface SovereignDamagePlanExecutor {
    float apply(float baseDamage);
}
