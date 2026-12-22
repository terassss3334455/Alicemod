package net.teramods.alicemod.mixin;

import java.util.List;

/**
 * Static diagnostic placeholder. This class is deliberately NOT an IMixinConfigPlugin.
 * No third-party Mixin config plugin is installed. Gameplay Mixins are declared
 * directly in alicemod.mixins.json and use the normal Mixin application lifecycle.
 */
public final class UECSMixinAuditPlugin {
    private UECSMixinAuditPlugin() { }

    public static List<String> snapshotLines() {
        return List.of(
                "mixinConfigPluginCallbacks=disabled",
                "reason=removed to avoid third-party Mixin onLoad interoperability conflict",
                "gameplayMixinConfig=alicemod.mixins.json (normal Mixin application remains enabled)"
        );
    }
}
