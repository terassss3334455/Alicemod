package net.teramods.alicemod.analyzer;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.EntityMountEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.teramods.alicemod.AliceMOD;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

/** Event-only observation hooks. Every handler is read-only and failure-isolated. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class InteractionObserver {
    private static final Map<UUID, String> LAST_STATE_FINGERPRINTS = new ConcurrentHashMap<>();
    private static final int MAX_TRACKED_ENTITIES = 10000;
    private InteractionObserver() {}

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onServerStarted(net.minecraftforge.event.server.ServerStartedEvent event) {
        safeStart(event.getServer());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onServerStopped(net.minecraftforge.event.server.ServerStoppedEvent event) {
        try { AnalyzerRuntime.flushIndex(); }
        catch (RuntimeException | LinkageError ignored) { }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onAttackEntity(AttackEntityEvent event) {
        if (event.getEntity().level().isClientSide) return;
        record("ATTACK_ENTITY", event.getTarget(), event.getEntity(), null, event.isCanceled(),
                event.isCanceled() ? "CANCELLED" : "NOT_CANCELLED", null, false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingAttack(LivingAttackEvent event) {
        if (event.getEntity().level().isClientSide) return;
        record("LIVING_ATTACK", event.getEntity(), event.getSource().getEntity(), event.getSource(),
                event.isCanceled(), event.isCanceled() ? "CANCELLED" : "NOT_CANCELLED", event.getAmount(), false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingHurt(LivingHurtEvent event) {
        if (event.getEntity().level().isClientSide) return;
        record("LIVING_HURT", event.getEntity(), event.getSource().getEntity(), event.getSource(),
                event.isCanceled(), event.isCanceled() ? "CANCELLED" : (event.getAmount() <= 0.0F ? "ZERO_DAMAGE" : "DAMAGE_EVENT_PASSED"),
                event.getAmount(), false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDamage(LivingDamageEvent event) {
        if (event.getEntity().level().isClientSide) return;
        record("LIVING_DAMAGE", event.getEntity(), event.getSource().getEntity(), event.getSource(),
                event.isCanceled(), event.isCanceled() ? "CANCELLED" : (event.getAmount() <= 0.0F ? "ZERO_DAMAGE" : "DAMAGE_EVENT_PASSED"),
                event.getAmount(), false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity().level().isClientSide) return;
        record("LIVING_DEATH", event.getEntity(), event.getSource().getEntity(), event.getSource(),
                event.isCanceled(), event.isCanceled() ? "DEATH_CANCELLED" : "DEATH_EVENT_PASSED", null, true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingHeal(LivingHealEvent event) {
        if (event.getEntity().level().isClientSide) return;
        record("LIVING_HEAL", event.getEntity(), null, null, event.isCanceled(),
                event.isCanceled() ? "HEAL_CANCELLED" : "HEAL_EVENT_PASSED", event.getAmount(), false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event.getEntity().level().isClientSide) return;
        record("ENTITY_JOIN_LEVEL", event.getEntity(), null, null, event.isCanceled(),
                event.isCanceled() ? "JOIN_CANCELLED" : "JOIN_EVENT_PASSED", null, true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event.getEntity().level().isClientSide) return;
        record("ENTITY_LEAVE_LEVEL", event.getEntity(), null, null, null,
                "LEAVE_EVENT_RECEIVED_NON_CANCELLABLE", null, true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onEntityMount(EntityMountEvent event) {
        Entity rider = event.getEntityMounting();
        if (rider == null || rider.level().isClientSide) return;
        Entity mount = event.getEntityBeingMounted();
        record(event.isDismounting() ? "ENTITY_DISMOUNT" : "ENTITY_MOUNT", rider, null, null,
                event.isCanceled(), event.isCanceled() ? "MOUNT_EVENT_CANCELLED" : "MOUNT_EVENT_PASSED", null, true, mount);
    }

    private static void safeStart(net.minecraft.server.MinecraftServer server) {
        try {
            AnalyzerRuntime.start();
            AnalyzerRuntime.requestStructureScan(server);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Interaction Analyzer startup failed; gameplay remains unchanged", failure);
        }
    }

    private static void record(String eventName, Entity target, Entity actor, DamageSource source,
                               Boolean cancelled, String result, Float amount, boolean lifecycle) {
        record(eventName, target, actor, source, cancelled, result, amount, lifecycle, null);
    }

    private static void record(String eventName, Entity target, Entity actor, DamageSource source,
                               Boolean cancelled, String result, Float amount, boolean lifecycle, Entity relatedEntity) {
        try {
            if (!AnalyzerRuntime.isEnabled() || target == null) return;
            JsonObject record = new JsonObject();
            record.addProperty("record_id", UUID.randomUUID().toString());
            record.addProperty("timestamp", Instant.now().toString());
            record.addProperty("dimension", target.level().dimension().location().toString());

            ResourceLocation targetKey = ForgeRegistries.ENTITY_TYPES.getKey(target.getType());
            addNullable(record, "target_entity_type", targetKey == null ? null : targetKey.toString());
            addNullable(record, "target_entity_uuid", target.getUUID().toString());

            ResourceLocation actorKey = actor == null ? null : ForgeRegistries.ENTITY_TYPES.getKey(actor.getType());
            Entity direct = source == null ? null : source.getDirectEntity();
            ResourceLocation directKey = direct == null ? null : ForgeRegistries.ENTITY_TYPES.getKey(direct.getType());
            ResourceLocation damageKey = source == null ? null : source.typeHolder().unwrapKey().map(key -> key.location()).orElse(null);
            String sourceNamespace = namespaceOf(damageKey);
            String sourceModBasis = isExternal(sourceNamespace) ? "DAMAGE_TYPE_NAMESPACE" : null;
            String sourceMod = isExternal(sourceNamespace) ? StructureAnalyzer.modIdForNamespace(sourceNamespace) : null;
            if (sourceMod == null) {
                String directNamespace = namespaceOf(directKey);
                String directMod = isExternal(directNamespace) ? StructureAnalyzer.modIdForNamespace(directNamespace) : null;
                if (directMod != null) {
                    sourceNamespace = directNamespace;
                    sourceMod = directMod;
                    sourceModBasis = "DIRECT_ENTITY_TYPE_NAMESPACE";
                }
            }
            if (sourceMod == null) {
                String actorNamespace = namespaceOf(actorKey);
                String actorMod = isExternal(actorNamespace) ? StructureAnalyzer.modIdForNamespace(actorNamespace) : null;
                if (actorMod != null) {
                    sourceNamespace = actorNamespace;
                    sourceMod = actorMod;
                    sourceModBasis = "ACTOR_ENTITY_TYPE_NAMESPACE";
                }
            }
            addNullable(record, "source_mod_id", sourceMod);
            addNullable(record, "source_mod_version", StructureAnalyzer.versionFor(sourceMod));
            String targetNamespace = namespaceOf(targetKey);
            String targetMod = isExternal(targetNamespace) ? StructureAnalyzer.modIdForNamespace(targetNamespace) : null;
            addNullable(record, "target_mod_id", targetMod);
            addNullable(record, "target_mod_version", StructureAnalyzer.versionFor(targetMod));

            record.addProperty("interaction_type", eventName);
            record.addProperty("result", result);
            record.addProperty("observed_event", eventName);
            record.addProperty("evidence_level", EvidenceManager.OBSERVED);
            record.addProperty("confidence", 1.0D);

            JsonArray tags = new JsonArray();
            boolean tagsAvailable = true;
            try {
                target.getType().builtInRegistryHolder().tags().forEach(tag -> tags.add("entity:" + tag.location()));
                if (source != null) source.typeHolder().tags().forEach(tag -> tags.add("damage:" + tag.location()));
            } catch (RuntimeException | LinkageError unavailable) {
                tagsAvailable = false;
            }
            record.add("observed_tag", tagsAvailable ? tags : JsonNull.INSTANCE);
            record.add("observed_api", JsonNull.INSTANCE);

            JsonObject state = stateOf(target);
            if (actor != null) {
                JsonObject actorState = stateOf(actor);
                state.add("actor", actorState);
            }
            record.add("observed_state", state);

            JsonObject details = new JsonObject();
            addNullable(details, "damage_type", damageKey == null ? null : damageKey.toString());
            addNullable(details, "actor_entity_type", actorKey == null ? null : actorKey.toString());
            addNullable(details, "actor_runtime_class", actor == null ? null : actor.getClass().getName());
            addNullable(details, "direct_entity_type", directKey == null ? null : directKey.toString());
            if (amount != null) details.addProperty("event_amount", amount);
            if (cancelled == null) details.add("event_cancelled", JsonNull.INSTANCE);
            else details.addProperty("event_cancelled", cancelled);
            details.addProperty("event_cancellable", cancelled != null);
            details.addProperty("causal_attribution", "NOT_ESTABLISHED_BY_EVENT_OBSERVATION");
            addNullable(details, "source_mod_namespace", sourceNamespace);
            addNullable(details, "target_mod_namespace", targetNamespace);
            addNullable(details, "source_mod_attribution_basis", sourceModBasis);
            addNullable(details, "source_mod_attribution_evidence", sourceMod == null ? EvidenceManager.UNKNOWN : EvidenceManager.INFERRED);
            addNullable(details, "target_mod_attribution_evidence", targetMod == null ? EvidenceManager.UNKNOWN : EvidenceManager.INFERRED);
            details.addProperty("observer_priority", "LOWEST");
            details.addProperty("observation_scope", "EVENT_HANDLER_OBSERVED_AT_LOWEST_PRIORITY_NOT_FINAL_OUTCOME");
            if ("ENTITY_LEAVE_LEVEL".equals(eventName)) {
                details.addProperty("leave_level_semantics", "ENTITY_LEFT_THIS_LEVEL_OR_WAS_UNLOADED; PERMANENT_DELETION_NOT_CONFIRMED");
            }
            addNullable(details, "target_runtime_class", target.getClass().getName());
            if (relatedEntity != null) {
                ResourceLocation relatedKey = ForgeRegistries.ENTITY_TYPES.getKey(relatedEntity.getType());
                addNullable(details, "related_entity_type", relatedKey == null ? null : relatedKey.toString());
                addNullable(details, "related_entity_uuid", relatedEntity.getUUID().toString());
                addNullable(details, "related_entity_runtime_class", relatedEntity.getClass().getName());
            }
            details.addProperty("confidence_scope", "EVENT_FIELD_CAPTURE_CONFIDENCE_NOT_CAUSAL_CONFIDENCE");
            record.add("additional_information", details);

            addNullable(record, "related_class", actor != null ? actor.getClass().getName()
                    : (direct != null ? direct.getClass().getName() : target.getClass().getName()));
            record.add("related_method", JsonNull.INSTANCE);
            record.add("classification", DefenseClassificationEngine.classify(Boolean.TRUE.equals(cancelled),
                    eventName.startsWith("LIVING_HURT") || eventName.startsWith("LIVING_DAMAGE") || eventName.startsWith("LIVING_ATTACK"),
                    amount, lifecycle, tagsAvailable && tags.size() > 0, hasObservedState(state)));

            AnalyzerRuntime.recordInteraction(record);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.debug("Interaction Analyzer skipped an event after an isolated observer error", failure);
        }
    }

    private static JsonObject stateOf(Entity entity) {
        JsonObject state = new JsonObject();
        state.addProperty("alive", entity.isAlive());
        state.addProperty("removed", entity.isRemoved());
        state.addProperty("invulnerable", entity.isInvulnerable());
        state.addProperty("silent", entity.isSilent());
        if (entity instanceof LivingEntity living) {
            state.addProperty("health", living.getHealth());
            state.addProperty("max_health", living.getMaxHealth());
        }
        if (entity instanceof Mob mob) state.addProperty("no_ai", mob.isNoAi());
        JsonArray keys = new JsonArray();
        boolean persistentDataAvailable = true;
        boolean persistentKeysTruncated = false;
        try {
            Set<String> persistentKeys = entity.getPersistentData().getAllKeys();
            persistentKeysTruncated = persistentKeys.size() > 128;
            persistentKeys.stream().limit(128).sorted().forEach(keys::add);
        } catch (RuntimeException | LinkageError unavailable) {
            persistentDataAvailable = false;
        }
        state.add("persistent_data_keys", persistentDataAvailable ? keys : JsonNull.INSTANCE);
        state.add("persistent_data_keys_truncated", persistentDataAvailable
                ? new com.google.gson.JsonPrimitive(persistentKeysTruncated) : JsonNull.INSTANCE);
        String fingerprint = state.toString();
        String previous = LAST_STATE_FINGERPRINTS.put(entity.getUUID(), fingerprint);
        state.addProperty("previous_state_available", previous != null);
        if (previous == null) state.add("changed_since_previous_observation", JsonNull.INSTANCE);
        else state.addProperty("changed_since_previous_observation", !previous.equals(fingerprint));
        if (LAST_STATE_FINGERPRINTS.size() > MAX_TRACKED_ENTITIES) {
            LAST_STATE_FINGERPRINTS.keySet().stream().limit(1000).forEach(LAST_STATE_FINGERPRINTS::remove);
        }
        return state;
    }

    private static boolean hasObservedState(JsonObject state) {
        if (state.has("invulnerable") && state.get("invulnerable").getAsBoolean()) return true;
        return state.has("persistent_data_keys") && state.get("persistent_data_keys").isJsonArray()
                && state.getAsJsonArray("persistent_data_keys").size() > 0;
    }

    private static String namespaceOf(ResourceLocation id) { return id == null ? null : id.getNamespace(); }
    private static boolean isExternal(String id) { return id != null && !id.isBlank() && !"minecraft".equals(id); }

    private static void addNullable(JsonObject target, String key, String value) {
        if (value == null || value.isBlank()) target.add(key, JsonNull.INSTANCE);
        else target.addProperty(key, value);
    }
}
