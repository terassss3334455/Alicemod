package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.teramods.alicemod.sovereign.SovereignPlayerActorService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Compatibility query bridge for Actor-backed Players. They are intentionally absent
 * from PersistentEntitySectionManager and EntityLookup, but normal bounded EntityGetter
 * searches are allowed to observe them through ServerLevel's query collector. The
 * EntityGetter AABB wrapper still applies its own bounds predicate, and the supplied
 * type filter/predicate are both honored here.
 */
@Mixin(value = ServerLevel.class, priority = 1200)
public abstract class SovereignPlayerActorEntityQueryMixin {
    @Inject(method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Ljava/util/function/Predicate;Ljava/util/List;)V",
            at = @At("RETURN"), require = 0)
    private <T extends Entity> void alicemod$includeActorPlayers(
            EntityTypeTest<Entity, T> typeTest, Predicate<? super T> predicate,
            List<? super T> result, CallbackInfo ci) {
        if (!SovereignPlayerActorService.isEntitylessPlayerModeEnabled()) return;
        ServerLevel level = (ServerLevel)(Object)this;
        for (ServerPlayer player : level.players()) {
            if (!SovereignPlayerActorService.isDetached(player)) continue;
            T typed = typeTest.tryCast(player);
            if (typed != null && predicate.test(typed) && !result.contains(typed)) result.add(typed);
        }
    }

    @Inject(method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Ljava/util/function/Predicate;Ljava/util/List;I)V",
            at = @At("RETURN"), require = 0)
    private <T extends Entity> void alicemod$includeActorPlayersLimited(
            EntityTypeTest<Entity, T> typeTest, Predicate<? super T> predicate,
            List<? super T> result, int limit, CallbackInfo ci) {
        if (limit <= 0 || result.size() >= limit) return;
        if (!SovereignPlayerActorService.isEntitylessPlayerModeEnabled()) return;
        ServerLevel level = (ServerLevel)(Object)this;
        for (ServerPlayer player : level.players()) {
            if (result.size() >= limit) break;
            if (!SovereignPlayerActorService.isDetached(player)) continue;
            T typed = typeTest.tryCast(player);
            if (typed != null && predicate.test(typed) && !result.contains(typed)) result.add(typed);
        }
    }

    @Inject(method = "getEntity(I)Lnet/minecraft/world/entity/Entity;", at = @At("RETURN"), cancellable = true, require = 0)
    private void alicemod$resolveActorPlayerById(int id, CallbackInfoReturnable<Entity> cir) {
        if (!SovereignPlayerActorService.isEntitylessPlayerModeEnabled() || cir.getReturnValue() != null) return;
        ServerLevel level = (ServerLevel)(Object)this;
        for (ServerPlayer player : level.players()) {
            if (player.getId() == id && SovereignPlayerActorService.isDetached(player)) {
                cir.setReturnValue(player);
                return;
            }
        }
    }

    @Inject(method = "getEntity(Ljava/util/UUID;)Lnet/minecraft/world/entity/Entity;", at = @At("RETURN"), cancellable = true, require = 0)
    private void alicemod$resolveActorPlayerByUuid(UUID id, CallbackInfoReturnable<Entity> cir) {
        if (!SovereignPlayerActorService.isEntitylessPlayerModeEnabled() || cir.getReturnValue() != null || id == null) return;
        ServerLevel level = (ServerLevel)(Object)this;
        for (ServerPlayer player : level.players()) {
            if (player.getUUID().equals(id) && SovereignPlayerActorService.isDetached(player)) {
                cir.setReturnValue(player);
                return;
            }
        }
    }
}
