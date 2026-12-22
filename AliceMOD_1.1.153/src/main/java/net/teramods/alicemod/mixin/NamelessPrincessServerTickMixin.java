package net.teramods.alicemod.mixin;

import net.minecraft.server.MinecraftServer;
import net.teramods.alicemod.sovereign.NamelessPrincessAuthority;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.SovereignWorldReentryService;
import net.teramods.alicemod.uecs.UECS;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.function.BooleanSupplier;

/**
 * Server-thread authority bridge.
 *
 * external event transformations removes most third-party @Inject handlers, but its own Mixin
 * filter leaves non-@Inject injection annotations intact. Redirecting the
 * normal tickChildren call keeps the Princess authority on the real server
 * thread, before world entity ticks, without relying on Forge EventBus delivery.
 */
@Pseudo
@Mixin(value = MinecraftServer.class, priority = 3000)
public abstract class NamelessPrincessServerTickMixin {
    @Shadow public abstract void tickChildren(BooleanSupplier hasTime);

    @Redirect(
            method = "tickServer(Ljava/util/function/BooleanSupplier;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;tickChildren(Ljava/util/function/BooleanSupplier;)V"),
            require = 0
    )
    private void alicemod$advanceAuthorityBeforeWorldTicks(MinecraftServer server, BooleanSupplier hasTime) {
        // A heartbeat here proves this actual Redirect body ran; it is distinct from
        // the separate Forge-event fallback that can also advance the idempotent authority.
        UECS.observeTaskState("mixin:nameless-princess-server-tick-redirect",
                NamelessPrincessServerTickMixin.class.getName(), true, server.getTickCount());
        // external event transformations filters ordinary third-party @Inject bodies. Keep the Aegis
        // watchdog inside this existing non-@Inject server-thread redirect so it
        // still runs after the complete world tick pass and does not add a second
        // competing hook to MinecraftServer#tickServer.
        NamelessAegisProtection.beginServerTick(server);
        try {
            NamelessPrincessAuthority.onServerBooting(server);
            NamelessPrincessAuthority.tickFromServerMixin(server);
            this.tickChildren(hasTime);
        } finally {
            try {
                // The same-save reconstruction service was previously never advanced;
                // the client received PREPARE and then waited forever for COMMIT.
                SovereignWorldReentryService.tick(server);
            } finally {
                NamelessAegisProtection.endServerTick(server);
            }
        }
    }
}
