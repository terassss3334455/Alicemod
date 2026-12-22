package net.teramods.alicemod.sovereign;

import net.minecraft.world.entity.Entity;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.event.entity.EntityEvent;
import net.teramods.alicemod.AliceMOD;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Filters only death-trigger events that refer to an exact entity/managed actor currently
 * being erased. This does not cancel the target's final removal; it skips listener dispatch.
 */
public final class SovereignDeathTriggerGate {
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();
    private static final String[] TRIGGER_WORDS = {
            "death", "died", "killed", "kill", "corpse", "remains", "afterdeath",
            "reviv", "resurrect", "respawn", "soul", "grave", "tomb", "loot",
            "drop", "experience", "ondead", "ondeath"
    };
    private static final String[] SUPPRESS_ACTION_WORDS = {"drop", "loot", "experience", "xp"};

    private SovereignDeathTriggerGate() { }

    /** True when this event must not be delivered to death-trigger subscriber classes. */
    public static boolean shouldSuppressDispatch(Event event) {
        if (event == null || !isDeathTriggerEvent(event.getClass())) return false;
        Object subject = findExactSubject(event);
        if (subject instanceof Entity entity && SovereignDigitalErasureService.isActiveTarget(entity)) {
            reportOnce(event, entity.getUUID().toString());
            return true;
        }
        if (subject != null && SovereignManagedErasureService.isActiveTargetInstance(subject)) {
            reportOnce(event, "managed:" + subject.getClass().getName());
            return true;
        }
        return false;
    }

    /** EventBus.post returns true for cancelled events; only loot/XP actions should be cancelled. */
    public static boolean shouldCancelAction(Event event) {
        String name = event.getClass().getName().toLowerCase(Locale.ROOT);
        for (String word : SUPPRESS_ACTION_WORDS) if (name.contains(word)) return true;
        return false;
    }

    /** Adapter entry point for direct Entity death callbacks that bypass EventBus. */
    public static boolean shouldSuppressEntityDeathTrigger(Entity target) {
        return SovereignDigitalErasureService.isActiveTarget(target);
    }

    /** Adapter entry point for non-Entity targets and mod-owned custom death callbacks. */
    public static boolean shouldSuppressManagedDeathTrigger(String adapterId, String stableIdentityKey) {
        return SovereignManagedErasureService.isActiveStableIdentity(adapterId, stableIdentityKey);
    }

    private static boolean isDeathTriggerEvent(Class<?> type) {
        for (Class<?> cursor = type; cursor != null && cursor != Object.class; cursor = cursor.getSuperclass()) {
            String name = cursor.getSimpleName().toLowerCase(Locale.ROOT);
            for (String word : TRIGGER_WORDS) {
                if (word.equals("kill") && name.contains("skill")) continue;
                if (name.contains(word)) return true;
            }
        }
        return false;
    }

    private static Object findExactSubject(Event event) {
        if (event instanceof EntityEvent entityEvent) {
            Entity subject = entityEvent.getEntity();
            if (SovereignDigitalErasureService.isActiveTarget(subject)) return subject;
        }
        // Custom Forge events are allowed to expose a private entity/actor field. Inspect only
        // the already-created event object; never scan or initialize classes from a JAR.
        for (Class<?> cursor = event.getClass(); cursor != null && cursor != Event.class && cursor != Object.class;
             cursor = cursor.getSuperclass()) {
            for (Field field : cursor.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                try {
                    if (!field.canAccess(event) && !field.trySetAccessible()) continue;
                    Object value = field.get(event);
                    if (value instanceof Entity entity && SovereignDigitalErasureService.isActiveTarget(entity)) return entity;
                    if (value != null && SovereignManagedErasureService.isActiveTargetInstance(value)) return value;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static void reportOnce(Event event, String identity) {
        String key = event.getClass().getName() + "|" + identity;
        if (REPORTED.add(key)) {
            AliceMOD.LOGGER.info("[SOVEREIGN-DEATH-GATE] skipped death-trigger listener dispatch event={} identity={}",
                    event.getClass().getName(), identity);
        }
    }
}
