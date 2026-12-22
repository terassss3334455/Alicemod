package net.teramods.alicemod.sovereign;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.SovereignAttackTransactionStateMachine.State;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Map;

/**
 * AliceMOD-owned damage/death channel. The standard LivingEntity hurt pipeline is the
 * authority; an explicit adapter is required for a mod-specific nonstandard health model.
 */
public final class SovereignDamageSystem {
    private static final ResourceKey<DamageType> DAMAGE_TYPE = ResourceKey.create(
            Registries.DAMAGE_TYPE, new ResourceLocation("alicemod", "sovereign"));
    private static final ResourceKey<DamageType> PLAYER_TERMINATION_TYPE = ResourceKey.create(
            Registries.DAMAGE_TYPE, new ResourceLocation("alicemod", "player_termination"));
    public enum DeliveryOutcome {
        APPLIED_VERIFIED, ACCEPTED_UNVERIFIED, PROTECTED, INVALID_CONTEXT, INVALID_DAMAGE_PLAN,
        TRANSACTION_REJECTED, ADAPTER_REJECTED, HURT_REJECTED, HURT_EXCEPTION
    }
    private static final Map<DeliveryOutcome, AtomicLong> DELIVERY_COUNTS = new ConcurrentHashMap<>();
    private static volatile String lastDelivery = "none";

    private SovereignDamageSystem() { }

    /** Shared bounded diagnostic ledger for all AliceMOD damage deliveries. */
    public static void recordDeliveryOutcome(UUID operationId, Entity target,
                                             DeliveryOutcome outcome, String detail) {
        if (outcome == null) return;
        DELIVERY_COUNTS.computeIfAbsent(outcome, ignored -> new AtomicLong()).incrementAndGet();
        String targetId = target == null ? "none" : target.getUUID().toString();
        String reason = detail == null ? "unspecified" : detail.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
        if (reason.length() > 96) reason = reason.substring(0, 96);
        lastDelivery = outcome + " op=" + (operationId == null ? "none" : operationId)
                + " target=" + targetId + " reason=" + reason;
    }

    public static String deliveryStatusLine() {
        StringBuilder result = new StringBuilder("Damage delivery:");
        for (DeliveryOutcome outcome : DeliveryOutcome.values()) {
            long count = DELIVERY_COUNTS.getOrDefault(outcome, new AtomicLong()).get();
            if (count > 0) result.append(' ').append(outcome).append('=').append(count);
        }
        return result.append(" | last=").append(lastDelivery).toString();
    }

    public static DamageSource createSource(ServerLevel level, Entity attacker) {
        if (level == null) throw new IllegalArgumentException("server level is required");
        try {
            Holder<DamageType> type = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                    .getHolderOrThrow(DAMAGE_TYPE);
            return attacker == null ? new DamageSource(type) : new DamageSource(type, attacker, attacker);
        } catch (Throwable unavailableDataPackType) {
            return level.damageSources().magic();
        }
    }

    /**
     * Terminal-only ServerPlayer damage source. The data-pack tag bypasses vanilla
     * invulnerability/creative-mode rejection; AliceMOD Aegis and Ritual protections are
     * checked before this source is ever used and remain authoritative.
     */
    public static DamageSource createPlayerTerminationSource(ServerLevel level, Entity attacker) {
        if (level == null) throw new IllegalArgumentException("server level is required");
        Holder<DamageType> type = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(PLAYER_TERMINATION_TYPE);
        return attacker == null ? new DamageSource(type) : new DamageSource(type, attacker, attacker);
    }

    /** Normal, non-terminal AliceMOD damage using the Sovereign damage type. */
    public static boolean applyDamage(LivingEntity target, Entity attacker, float amount) {
        if (target == null || !(target.level() instanceof ServerLevel level)) return false;
        DamageSource source;
        try { source = createSource(level, attacker); }
        catch (Throwable unavailableDamageType) { source = level.damageSources().magic(); }
        return applyDamageWithSource(target, attacker, source, amount);
    }

    /**
     * Transactional damage entry point for existing AliceMOD attacks that already choose
     * their own vanilla/Forge DamageSource. The source and mitigation semantics are retained.
     */
    public static boolean applyDamageWithSource(LivingEntity target, Entity attacker,
                                                DamageSource source, float amount) {
        return applyPlannedDamageWithSource(target, attacker, source, amount, 1.0F, 0.0F);
    }

    /** Applies an immutable damage plan with a generated or caller-supplied DamageSource. */
    public static boolean applyPlannedDamage(LivingEntity target, Entity attacker, float baseAmount,
                                             float multiplier, float flatBonus) {
        if (target == null || !(target.level() instanceof ServerLevel level)) return false;
        DamageSource source;
        try { source = createSource(level, attacker); }
        catch (Throwable unavailableDamageType) { source = level.damageSources().magic(); }
        return applyPlannedDamageWithSource(target, attacker, source, baseAmount, multiplier, flatBonus);
    }

    public static boolean applyPlannedDamageWithSource(LivingEntity target, Entity attacker, DamageSource source,
                                                        float baseAmount, float multiplier, float flatBonus) {
        if (target == null || source == null || target.level().isClientSide
                || !(target.level() instanceof ServerLevel level) || !Float.isFinite(baseAmount)
                || !Float.isFinite(multiplier) || !Float.isFinite(flatBonus)
                || baseAmount <= 0.0F || multiplier < 0.0F
                || level.getServer() == null || !level.getServer().isSameThread()
                || !target.isAlive() || target.isDeadOrDying()) {
            recordDeliveryOutcome(null, target, DeliveryOutcome.INVALID_CONTEXT, "invalid-target-source-or-server-thread");
            return false;
        }
        if (NamelessAegisProtection.isDeathProtected(target)) {
            recordDeliveryOutcome(null, target, DeliveryOutcome.PROTECTED, "alicemod-aegis-protection");
            return false;
        }

        UUID attackId = SovereignAttackTransactionService.begin(level, target, attacker, "damage");
        if (attackId == null) {
            recordDeliveryOutcome(null, target, DeliveryOutcome.TRANSACTION_REJECTED, "transaction-ledger-refused-request");
            return false;
        }
        SovereignAttackTransactionService.transition(level, attackId, State.VALIDATED,
                "server-side exact target validated");
        SovereignAttackTransactionService.transition(level, attackId, State.EXECUTING,
                "compiled damage plan then normal LivingEntity hurt pipeline");

        float effectiveAmount = SovereignDynamicDamageCompiler.apply(baseAmount, multiplier, flatBonus);
        if (!Float.isFinite(effectiveAmount) || effectiveAmount <= 0.0F) {
            SovereignAttackTransactionService.transition(level, attackId, State.FAILED,
                    "damage-plan-produced-nonpositive-result");
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.INVALID_DAMAGE_PLAN, "compiled-plan-nonpositive-or-nonfinite");
            return false;
        }

        float healthBefore = target.getHealth();
        float absorptionBefore = target.getAbsorptionAmount();
        SovereignDamageAdapterRegistry.Outcome adapterOutcome;
        try {
            adapterOutcome = SovereignDamageAdapterRegistry.applyDamage(
                    target, attacker, level, source, effectiveAmount);
        } catch (Throwable adapterFailure) {
            adapterOutcome = SovereignDamageAdapterRegistry.Outcome.REJECTED;
        }

        boolean accepted = false;
        if (adapterOutcome == SovereignDamageAdapterRegistry.Outcome.NOT_HANDLED) {
            try (SovereignPriorityController.Scope owned = SovereignPriorityController.enter(
                    target, SovereignPriorityController.Priority.OWN_COMBAT_ATTACK, effectiveAmount)) {
                accepted = target.hurt(source, effectiveAmount);
            } catch (Throwable damageFailure) {
                SovereignAttackTransactionService.transition(level, attackId, State.FAILED,
                        "hurt-threw-" + damageFailure.getClass().getSimpleName());
                recordDeliveryOutcome(attackId, target, DeliveryOutcome.HURT_EXCEPTION,
                        damageFailure.getClass().getSimpleName());
                return false;
            }
        } else if (adapterOutcome == SovereignDamageAdapterRegistry.Outcome.REJECTED) {
            SovereignAttackTransactionService.transition(level, attackId, State.FAILED,
                    "owner-damage-adapter-rejected-or-failed-closed");
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.ADAPTER_REJECTED,
                    "owner-adapter-authoritatively-rejected-or-threw");
            return false;
        } else {
            // APPLIED is an explicit adapter contract: the owner already verified its
            // private health model through its own documented public API.
            accepted = true;
        }

        if (!accepted) {
            SovereignAttackTransactionService.transition(level, attackId, State.FAILED,
                    "ordinary-hurt-pipeline-rejected-or-fully-resisted");
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.HURT_REJECTED,
                    "hurt-returned-false-or-pipeline-rejected");
            return false;
        }

        SovereignAttackTransactionService.transition(level, attackId, State.COMMITTED,
                adapterOutcome == SovereignDamageAdapterRegistry.Outcome.APPLIED
                        ? "owner-damage-adapter-reported-applied" : "ordinary-hurt-pipeline-accepted");
        boolean terminalState = !target.isAlive() || target.isDeadOrDying();
        boolean observableChange = target.getHealth() < healthBefore
                || target.getAbsorptionAmount() < absorptionBefore || terminalState;
        if (terminalState) {
            SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.DEATH_PENDING,
                    "sovereign-damage-result", attackId);
        }
        if (adapterOutcome == SovereignDamageAdapterRegistry.Outcome.APPLIED || observableChange) {
            SovereignAttackTransactionService.transition(level, attackId, State.VERIFIED,
                    adapterOutcome == SovereignDamageAdapterRegistry.Outcome.APPLIED
                            ? "owner-adapter-verified-owner-managed-application"
                            : "health-absorption-or-terminal-state-change-observed");
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.APPLIED_VERIFIED,
                    adapterOutcome == SovereignDamageAdapterRegistry.Outcome.APPLIED
                            ? "owner-adapter-verified" : "world-state-delta-observed");
        } else {
            // Do not replay a request that returned accepted: a deferred external side effect
            // could otherwise be applied twice. Record the uncertain delivery distinctly.
            SovereignAttackTransactionService.transition(level, attackId, State.RECOVERY_PENDING,
                    "hurt-accepted-but-no-immediate-health-absorption-or-death-delta");
            SovereignAttackTransactionService.transition(level, attackId, State.FAILED,
                    "accepted-without-verifiable-application; automatic-replay-suppressed");
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.ACCEPTED_UNVERIFIED,
                    "accepted-no-observable-state-change-replay-suppressed");
        }
        // The boolean is a strict success signal: callers only trigger hit-confirmation
        // effects when a target-state change or owner-adapter verification was observed.
        return adapterOutcome == SovereignDamageAdapterRegistry.Outcome.APPLIED || observableChange;
    }

    public enum TerminalDeathOutcome { VANILLA_DEATH_STARTED, OWNER_ADAPTER_ACCEPTED, REJECTED }

    /**
     * Starts death through an explicit owner adapter or the public hurt/death pipeline.
     * An adapter is authoritative for the entity classes it supports; otherwise normal
     * damage is used. No private fields or bypass invokers are used.
     */
    public static TerminalDeathOutcome applyTerminalDeath(LivingEntity target, DamageSource source,
                                                          float amount, UUID attackId) {
        if (target == null || source == null || target instanceof Player
                || !SovereignPriorityController.isOwnedAbilityAttack(target)
                || !SovereignPriorityController.isFinalizing(target)
                || !(target.level() instanceof ServerLevel level) || level.getServer() == null
                || !level.getServer().isSameThread()) {
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.INVALID_CONTEXT,
                    "terminal-death-precondition-rejected");
            return TerminalDeathOutcome.REJECTED;
        }
        if (NamelessAegisProtection.isDeathProtected(target)) {
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.PROTECTED,
                    "alicemod-aegis-protection");
            return TerminalDeathOutcome.REJECTED;
        }
        if (target.isDeadOrDying() || !target.isAlive()) {
            SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.DEATH_PENDING,
                    "terminal-request-arrived-after-death-already-started", attackId);
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.APPLIED_VERIFIED,
                    "target-already-in-death-lifecycle");
            return TerminalDeathOutcome.VANILLA_DEATH_STARTED;
        }

        float effectiveAmount = SovereignDynamicDamageCompiler.apply(amount, 1.0F, 0.0F);
        if (!Float.isFinite(effectiveAmount) || effectiveAmount <= 0.0F) {
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.INVALID_DAMAGE_PLAN,
                    "terminal-damage-plan-nonpositive-or-nonfinite");
            return TerminalDeathOutcome.REJECTED;
        }
        float healthBefore = target.getHealth();
        float absorptionBefore = target.getAbsorptionAmount();
        SovereignDamageAdapterRegistry.Outcome adapterOutcome;
        try {
            adapterOutcome = SovereignDamageAdapterRegistry.applyDeath(
                    target, source.getEntity(), level, source, effectiveAmount);
        } catch (Throwable adapterFailure) {
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.ADAPTER_REJECTED,
                    "terminal-adapter-threw-" + adapterFailure.getClass().getSimpleName());
            return TerminalDeathOutcome.REJECTED;
        }
        if (adapterOutcome == SovereignDamageAdapterRegistry.Outcome.APPLIED) {
            SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.DEATH_PENDING,
                    "owner-adapter-accepted-terminal-death", attackId);
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.APPLIED_VERIFIED,
                    "owner-death-adapter-verified-terminal-state");
            return TerminalDeathOutcome.OWNER_ADAPTER_ACCEPTED;
        }
        if (adapterOutcome == SovereignDamageAdapterRegistry.Outcome.REJECTED) {
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.ADAPTER_REJECTED,
                    "owner-death-adapter-authoritatively-rejected");
            return TerminalDeathOutcome.REJECTED;
        }

        final boolean hurtAccepted;
        try {
            hurtAccepted = target.hurt(source, effectiveAmount);
        } catch (Throwable ignoredDamageFailure) {
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.HURT_EXCEPTION,
                    "terminal-hurt-threw-" + ignoredDamageFailure.getClass().getSimpleName());
            return TerminalDeathOutcome.REJECTED;
        }
        if (target.isDeadOrDying() || !target.isAlive()) {
            SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.DEATH_PENDING,
                    "sovereign-terminal-hurt-entered-death-lifecycle", attackId);
            recordDeliveryOutcome(attackId, target, DeliveryOutcome.APPLIED_VERIFIED,
                    "death-state-observed-after-hurt");
            return TerminalDeathOutcome.VANILLA_DEATH_STARTED;
        }
        boolean changed = target.getHealth() < healthBefore || target.getAbsorptionAmount() < absorptionBefore;
        recordDeliveryOutcome(attackId, target,
                changed ? DeliveryOutcome.APPLIED_VERIFIED
                        : hurtAccepted ? DeliveryOutcome.ACCEPTED_UNVERIFIED : DeliveryOutcome.HURT_REJECTED,
                changed ? "health-or-absorption-decreased"
                        : hurtAccepted ? "hurt-accepted-without-observable-state-change"
                        : "hurt-returned-false-no-state-change");
        return TerminalDeathOutcome.REJECTED;
    }

}
