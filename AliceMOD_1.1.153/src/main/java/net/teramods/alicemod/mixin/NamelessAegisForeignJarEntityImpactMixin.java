package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import net.teramods.alicemod.sovereign.NamelessPlayerErasureService;
import net.teramods.alicemod.sovereign.SovereignErasureService;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Movement/visibility/removal ingress filters for protected players and AliceMOD-owned entities only. */
@Mixin(value = Entity.class, priority = 2147483647)
public abstract class NamelessAegisForeignJarEntityImpactMixin {
    @Unique
    private Entity alicemod$foreignJarSelf() { return (Entity)(Object)this; }
    @Unique
    private boolean alicemod$isForeignJarBlocked(String operation) {
        return NamelessPlayerErasureService.shouldBlockExternalMutation(alicemod$foreignJarSelf())
                || NamelessAegisForeignJarGate.shouldBlockEntityMutation(alicemod$foreignJarSelf(), operation);
    }

    @Inject(method = "setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockForeignJarVelocity(Vec3 movement, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.setDeltaMovement(Vec3)")) ci.cancel();
    }

    @Inject(method = "setDeltaMovement(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarVelocity(double x, double y, double z, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.setDeltaMovement(DDD)")) ci.cancel();
    }

    @Inject(method = "setPos(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarPosition(double x, double y, double z, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.setPos")) ci.cancel();
    }

    @Inject(method = "setPosRaw(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarRawPosition(double x, double y, double z, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.setPosRaw")) ci.cancel();
    }

    @Inject(method = "setPos(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockForeignJarVectorPosition(Vec3 position, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.setPos(Vec3)")) ci.cancel();
    }

    @Inject(method = "absMoveTo(DDDFF)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarAbsoluteMove(double x, double y, double z, float yaw, float pitch,
                                                       CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.absMoveTo")) ci.cancel();
    }

    @Inject(method = "absMoveTo(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarAbsoluteMovePositionOnly(double x, double y, double z, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.absMoveTo(position)")) ci.cancel();
    }

    @Inject(method = "moveTo(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarMovePositionOnly(double x, double y, double z, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.moveTo(position)")) ci.cancel();
    }

    @Inject(method = "moveTo(DDDFF)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarMoveTo(double x, double y, double z, float yaw, float pitch,
                                                 CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.moveTo")) ci.cancel();
    }

    @Inject(method = "addDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockForeignJarAddVelocity(Vec3 movement, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.addDeltaMovement")) ci.cancel();
    }

    @Inject(method = "push(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarPush(double x, double y, double z, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.push")) ci.cancel();
    }

    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockForeignJarPushEntity(Entity source, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.push(Entity)")) ci.cancel();
    }


    @Inject(method = "startRiding(Lnet/minecraft/world/entity/Entity;Z)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockForeignVehicleMount(Entity vehicle, boolean force,
                                                    CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$isForeignJarBlocked("Entity.startRiding")) cir.setReturnValue(false);
    }

    @Inject(method = "stopRiding()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignForcedDismount(CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.stopRiding")) ci.cancel();
    }

    @Inject(method = "teleportRelative(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarRelativeTeleport(double x, double y, double z, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.teleportRelative")) ci.cancel();
    }

    @Inject(method = "teleportTo(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarTeleport(double x, double y, double z, CallbackInfo ci) {
        if (alicemod$isForeignJarBlocked("Entity.teleportTo")) ci.cancel();
    }

    @Inject(method = "remove(Lnet/minecraft/world/entity/Entity$RemovalReason;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockForeignJarRemoval(Entity.RemovalReason reason, CallbackInfo ci) {
        Entity self = alicemod$foreignJarSelf();
        // The foreign-JAR gate must not intercept AliceMOD's own exact-object erasure.
        // This exemption is scoped to the active target and KILLED/DISCARDED only.
        if ((reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED)
                && (SovereignErasureService.isAuthorizedForRemoval(self)
                || SovereignBladeTrialService.isInternalRemovalAuthorized(self))) return;
        if (alicemod$isForeignJarBlocked("Entity.remove")) ci.cancel();
    }

    @Inject(method = "setInvisible(Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignVisibilityDisable(boolean invisible, CallbackInfo ci) {
        if (invisible && alicemod$isForeignJarBlocked("Entity.setInvisible(true)")) ci.cancel();
    }

    @Inject(method = "setSilent(Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignSilence(boolean silent, CallbackInfo ci) {
        if (silent && alicemod$isForeignJarBlocked("Entity.setSilent(true)")) ci.cancel();
    }

    @Inject(method = "setNoGravity(Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignNoGravity(boolean noGravity, CallbackInfo ci) {
        boolean divine = alicemod$foreignJarSelf() instanceof Player player
                && net.teramods.alicemod.sovereign.DivineAegisService.isActive(player);
        // Preserve the original Aegis behavior for ordinary wearers; divine mode also
        // rejects third-party attempts to restore gravity behind the mode's flight control.
        if ((noGravity || divine) && alicemod$isForeignJarBlocked("Entity.setNoGravity(" + noGravity + ")")) ci.cancel();
    }

    @Inject(method = "setInvulnerable(Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignInvulnerability(boolean invulnerable, CallbackInfo ci) {
        if (!invulnerable && alicemod$isForeignJarBlocked("Entity.setInvulnerable(false)")) ci.cancel();
    }
}
