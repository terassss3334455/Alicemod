package net.teramods.alicemod.mixin;

import net.minecraft.client.Minecraft;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.client.NamelessPrincessSummonKeybind;
import net.teramods.alicemod.client.SovereignHardReentryClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Drives AliceMOD's reconstruction and private summon input from the real vanilla
 * client logical tick. It is intentionally a Redirect (not an @Inject or Forge
 * ClientTickEvent listener) so the critical lifecycle is not dependent on those
 * event subscribers being delivered.
 */
@Pseudo
@Mixin(value = Minecraft.class, priority = 3000)
public abstract class SovereignHardReentryClientTickMixin {
    @Redirect(
            method = "runTick(Z)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;tick()V"),
            require = 1
    )
    private void alicemod$runIndependentClientServices(Minecraft minecraft) {
        // Mark the direct driver before vanilla dispatches ClientTickEvent, so the
        // event listener can remain a non-duplicating fallback on untransformed clients.
        SovereignHardReentryClient.markDirectVanillaTickDriverActive();
        minecraft.tick();
        try {
            SovereignHardReentryClient.tick(minecraft);
            SovereignHardReentryClient.onWorldAvailable(minecraft);
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] direct vanilla client-tick driver failed", failure);
        }
        try {
            NamelessPrincessSummonKeybind.tick(minecraft);
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[PRINCESS_SUMMON] direct key input driver failed", failure);
        }
    }
}
