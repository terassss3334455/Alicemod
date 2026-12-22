package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.teramods.alicemod.sovereign.SovereignAggressiveIsolation;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Last entity-index ingress gate. The two private insertion funnels are shared by
 * ordinary adds, no-event adds, and chunk-load restoration. Instance tombstones still
 * use exact UUID/token lineage. A whole JAR/namespace is denied only after the player
 * explicitly seals that module with the Digital Severance Blade.
 */
@Mixin(value = PersistentEntitySectionManager.class, priority = 2147483647)
public abstract class SovereignEntityIndexIngressMixin {
    @Inject(method = "addEntity(Lnet/minecraft/world/level/entity/EntityAccess;Z)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$gateEntityIndexAdd(EntityAccess access, boolean existing,
                                              CallbackInfoReturnable<Boolean> cir) {
        alicemod$check(access, cir);
    }

    // Forge adds this method to PersistentEntitySectionManager for the no-event path.
    // It has no Mojang/TSRG obfuscation mapping, so target the stable Forge-added
    // method name directly and omit the descriptor to avoid AP remap failure.
    @Inject(method = "addEntityWithoutEvent", remap = false,
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$gateEntityIndexAddWithoutEvent(EntityAccess access, boolean existing,
                                                          CallbackInfoReturnable<Boolean> cir) {
        alicemod$check(access, cir);
    }

    private static void alicemod$check(EntityAccess access, CallbackInfoReturnable<Boolean> cir) {
        if (access instanceof net.minecraft.server.level.ServerPlayer player
                && net.teramods.alicemod.sovereign.SovereignPlayerActorService.shouldRejectWorldRegistration(player)) {
            cir.setReturnValue(false);
            return;
        }
        if (!(access instanceof Entity entity) || !(entity.level() instanceof ServerLevel level)) return;
        // Reject persisted sword tombstones at the final manager boundary too; Forge's
        // chunk-restore/addEntityWithoutEvent path does not necessarily fire JoinLevelEvent.
        if (SovereignBladeTrialService.rejectTerminalReentry(entity)) {
            cir.setReturnValue(false);
            return;
        }
        // Consume the one-shot egg exemption only at the final storage boundary.
        boolean freshEgg = SovereignAggressiveIsolation.isFreshSpawnEggInstance(entity);
        if (freshEgg) SovereignAggressiveIsolation.consumeFreshSpawnEggMarker(entity);
        // A module/JAR ban is an explicit whole-module decision and therefore also
        // rejects fresh spawn-egg instances from that selected module. Instance-only
        // tombstones still honour the fresh-egg exemption.
        if (net.teramods.alicemod.sovereign.SovereignModuleIsolation.shouldRejectEntity(level, entity)
                || (!freshEgg && SovereignAggressiveIsolation.shouldRejectReappearance(level, entity))) {
            cir.setReturnValue(false);
        }
    }
}
