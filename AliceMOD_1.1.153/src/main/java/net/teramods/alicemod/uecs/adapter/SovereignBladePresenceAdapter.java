package net.teramods.alicemod.uecs.adapter;

import net.minecraft.world.entity.LivingEntity;
import net.teramods.alicemod.uecs.PresenceAdapter;
import net.teramods.alicemod.uecs.model.PresenceKey;
import net.teramods.alicemod.uecs.model.PresenceKind;
import net.teramods.alicemod.uecs.model.PresenceObservation;
import net.teramods.alicemod.uecs.model.PresenceState;

import java.util.EnumSet;
import java.util.Map;

/** Observes actions issued by the existing Nameless Sovereign Blade without changing combat. */
public final class SovereignBladePresenceAdapter implements PresenceAdapter<SovereignBladeAction> {
    @Override public PresenceKind kind() { return PresenceKind.CUSTOM_OBJECT; }
    @Override public boolean supports(Object subject) { return subject instanceof SovereignBladeAction action && action.wielder() != null; }

    @Override public PresenceObservation observe(SovereignBladeAction action, long serverTick) {
        LivingEntity wielder = action.wielder();
        String hand = safe(action.hand());
        String dimension = wielder.level().dimension().location().toString();
        String id = "nameless-sovereign-blade:" + wielder.getUUID() + ":" + hand;
        return new PresenceObservation(new PresenceKey(PresenceKind.CUSTOM_OBJECT, id),
                "net.teramods.alicemod.item.NamelessSovereignBladeItem",
                getClass().getClassLoader() == null ? "<bootstrap>" : getClass().getClassLoader().getClass().getName(),
                "alicemod", "alicemod:nameless_sovereign_blade", dimension, wielder.getUUID(), -1,
                EnumSet.of(PresenceState.REGISTERED, PresenceState.ACTIVE),
                Map.of("action", safe(action.action()),
                        "digitalErasureStarted", Boolean.toString(action.digitalErasureStarted()),
                        "terrainBlocks", Integer.toString(Math.max(0, action.terrainBlocks())),
                        "authority", "NamelessSovereignBladeItem/server",
                        "classLoaderIdentity", Integer.toHexString(System.identityHashCode(getClass().getClassLoader()))), serverTick);
    }

    private static String safe(String value) {
        if (value == null || value.isBlank()) return "unknown";
        return value.length() > 96 ? value.substring(0, 96) : value;
    }
}
