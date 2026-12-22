package net.teramods.alicemod.analyzer;

import com.google.gson.JsonArray;

import java.util.List;

/** Classifies only what the observer can support, and records causal uncertainty in each entry. */
public final class DefenseClassificationEngine {
    private DefenseClassificationEngine() {}

    static JsonArray classify(boolean eventCancelled, boolean damageEvent, Float amount,
                               boolean lifecycleEvent, boolean hasTags, boolean hasObservedState) {
        JsonArray result = new JsonArray();
        if (eventCancelled) {
            result.add(EvidenceManager.classification("EVENT_BASED", EvidenceManager.OBSERVED, 1.0D,
                    "Forge event cancellation was observed at LOWEST priority; the responsible listener and its reason are not exposed."));
        }
        if (damageEvent && amount != null && amount <= 0.0F) {
            result.add(EvidenceManager.classification("DAMAGE_BASED", EvidenceManager.OBSERVED, 1.0D,
                    "A non-positive damage amount was observed; this does not by itself prove which component caused it."));
        }
        if (hasTags) {
            result.add(EvidenceManager.classification("TAG_BASED", EvidenceManager.INFERRED, 0.35D,
                    "Entity or damage-type tags were present during the interaction; tag causality was not established."));
        }
        if (lifecycleEvent) {
            result.add(EvidenceManager.classification("ENTITY_BASED", EvidenceManager.OBSERVED, 0.45D,
                    "An entity lifecycle event was received; this does not establish a custom entity-management defence or permanent deletion."));
        }
        if (hasObservedState) {
            result.add(EvidenceManager.classification("STATE_BASED", EvidenceManager.OBSERVED, 0.3D,
                    "A public entity state flag or PersistentData key names were observed; the fields may be unrelated to defence."));
        }
        if (result.isEmpty()) {
            result.add(EvidenceManager.classification("UNKNOWN", EvidenceManager.UNKNOWN, 0.0D,
                    "No supported defense mechanism could be identified from the captured event."));
        }
        return result;
    }

    static JsonArray staticMixinClassification(boolean hasMixinMetadata) {
        JsonArray result = new JsonArray();
        if (hasMixinMetadata) {
            result.add(EvidenceManager.classification("MIXIN_BASED", EvidenceManager.STATIC_ANALYSIS, 1.0D,
                    "Mixin annotations/configuration were found in the JAR; successful runtime application is not verified."));
        }
        return result;
    }
}
