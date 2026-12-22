package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.teramods.alicemod.sovereign.SovereignPlayerActorService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Bounded EntityGetter bridge. It exposes detached Actor-backed players to vanilla
 * collision, projectile, sensing, and target queries without placing them back into
 * EntityLookup or EntitySectionStorage.
 */
@Mixin(value = Level.class, priority = 1200)
public abstract class SovereignPlayerActorLevelQueryMixin {
    @Inject(method = "getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",
            at = @At("RETURN"), cancellable = true, require = 0)
    private void alicemod$includeActorPlayersInEntityQueries(Entity except, AABB bounds,
            Predicate<? super Entity> predicate, CallbackInfoReturnable<List<Entity>> cir) {
        if (!SovereignPlayerActorService.isEntitylessPlayerModeEnabled()
                || !((Object)this instanceof ServerLevel level) || bounds == null || predicate == null) return;
        List<Entity> result = new ArrayList<>(cir.getReturnValue());
        for (ServerPlayer player : level.players()) {
            if (player == except || !SovereignPlayerActorService.isDetached(player)
                    || !player.getBoundingBox().intersects(bounds) || !predicate.test(player) || result.contains(player)) continue;
            result.add(player);
        }
        if (result.size() != cir.getReturnValue().size()) cir.setReturnValue(result);
    }

    @Inject(method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",
            at = @At("RETURN"), cancellable = true, require = 0)
    private <T extends Entity> void alicemod$includeActorPlayersByType(EntityTypeTest<Entity, T> typeTest,
            AABB bounds, Predicate<? super T> predicate, CallbackInfoReturnable<List<T>> cir) {
        if (!SovereignPlayerActorService.isEntitylessPlayerModeEnabled()
                || !((Object)this instanceof ServerLevel level) || bounds == null || predicate == null) return;
        List<T> result = new ArrayList<>(cir.getReturnValue());
        for (ServerPlayer player : level.players()) {
            if (!SovereignPlayerActorService.isDetached(player) || !player.getBoundingBox().intersects(bounds)) continue;
            T typed = typeTest.tryCast(player);
            if (typed != null && predicate.test(typed) && !result.contains(typed)) result.add(typed);
        }
        if (result.size() != cir.getReturnValue().size()) cir.setReturnValue(result);
    }

    @Inject(method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;Ljava/util/List;)V",
            at = @At("RETURN"), require = 0)
    private <T extends Entity> void alicemod$appendActorPlayersByType(EntityTypeTest<Entity, T> typeTest,
            AABB bounds, Predicate<? super T> predicate, List<? super T> output, CallbackInfo ci) {
        if (!SovereignPlayerActorService.isEntitylessPlayerModeEnabled()
                || !((Object)this instanceof ServerLevel level) || bounds == null || predicate == null || output == null) return;
        for (ServerPlayer player : level.players()) {
            if (!SovereignPlayerActorService.isDetached(player) || !player.getBoundingBox().intersects(bounds)) continue;
            T typed = typeTest.tryCast(player);
            if (typed != null && predicate.test(typed) && !output.contains(typed)) output.add(typed);
        }
    }

    @Inject(method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;Ljava/util/List;I)V",
            at = @At("RETURN"), require = 0)
    private <T extends Entity> void alicemod$appendActorPlayersByTypeLimited(EntityTypeTest<Entity, T> typeTest,
            AABB bounds, Predicate<? super T> predicate, List<? super T> output, int limit, CallbackInfo ci) {
        if (!SovereignPlayerActorService.isEntitylessPlayerModeEnabled()
                || !((Object)this instanceof ServerLevel level) || bounds == null || predicate == null || output == null || limit <= 0) return;
        for (ServerPlayer player : level.players()) {
            if (output.size() >= limit) break;
            if (!SovereignPlayerActorService.isDetached(player) || !player.getBoundingBox().intersects(bounds)) continue;
            T typed = typeTest.tryCast(player);
            if (typed != null && predicate.test(typed) && !output.contains(typed)) output.add(typed);
        }
    }
}
