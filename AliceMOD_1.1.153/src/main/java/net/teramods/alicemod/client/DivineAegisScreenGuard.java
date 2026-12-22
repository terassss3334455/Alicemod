package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLLoader;
import net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate;

/**
 * Protects Divine Aegis from forced third-party custom-screen replacement while
 * leaving player navigation untouched. Closing any screen is always allowed.
 */
public final class DivineAegisScreenGuard {
    private DivineAegisScreenGuard() { }

    public static boolean shouldBlock(Minecraft minecraft, Screen next) {
        if (minecraft == null || minecraft.player == null
                || !ClientDivineAegisState.isActive(minecraft.player.getUUID())) return false;

        // setScreen(null) is used by ESC, inventory-close, chat-close, pause-menu
        // navigation and disconnect flows. Never let a caller-origin heuristic veto it.
        if (next == null) return false;

        // The same-save re-entry screen is a mandatory AliceMOD maintenance surface.
        // Allow this exact in-mod Screen before consulting CodeSource: some ModLauncher
        // union URLs do not expose a resolvable ProtectionDomain even for our own JAR.
        if (next instanceof SovereignReentryScreen) return false;

        Class<?> target = next.getClass();
        if (SovereignActorIngressGate.isAliceModClass(target)) return false;

        // All native Minecraft and Forge screens remain available during Divine Aegis:
        // inventory, chat, pause, options, video settings, disconnect and loading UI.
        // The check is based on the exact artifact that defined the class, not its name.
        return !isVanillaOrForgeArtifact(target);
    }

    private static boolean isVanillaOrForgeArtifact(Class<?> type) {
        return type != null && (SovereignActorIngressGate.isSameArtifact(type, Minecraft.class)
                || SovereignActorIngressGate.isSameArtifact(type, Screen.class)
                || SovereignActorIngressGate.isSameArtifact(type, VanillaGuiOverlay.class)
                || SovereignActorIngressGate.isSameArtifact(type, ScreenEvent.class)
                || SovereignActorIngressGate.isSameArtifact(type, IEventBus.class)
                || SovereignActorIngressGate.isSameArtifact(type, ModList.class)
                || SovereignActorIngressGate.isSameArtifact(type, FMLLoader.class));
    }
}
