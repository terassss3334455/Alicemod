package net.teramods.alicemod.analyzer;

import com.google.gson.JsonObject;

/** Keeps evidence grades explicit; observations are not silently promoted to causal facts. */
public final class EvidenceManager {
    private EvidenceManager() {}

    public static final String CONFIRMED = "CONFIRMED";
    public static final String OBSERVED = "OBSERVED";
    public static final String STATIC_ANALYSIS = "STATIC_ANALYSIS";
    public static final String INFERRED = "INFERRED";
    public static final String UNKNOWN = "UNKNOWN";

    static JsonObject classification(String category, String evidence, double confidence, String note) {
        JsonObject value = new JsonObject();
        value.addProperty("category", category);
        value.addProperty("evidence_level", evidence);
        value.addProperty("confidence", Math.max(0.0D, Math.min(1.0D, confidence)));
        value.addProperty("note", note);
        return value;
    }
}
