package net.teramods.alicemod.analyzer;

/** Immutable-by-convention filters for searching persisted interaction records. Null means no filter. */
public final class AnalyzerSearchQuery {
    public String modId;
    public String modVersion;
    public String entityType;
    public String targetEntityUuid;
    public String classification;
    public String tag;
    public String event;
    public String api;
    public String damageType;
    public String evidenceLevel;
    public String fromTimestamp;
    public String toTimestamp;
    public String packageName;
    public String publicClass;
    public String publicMethod;
    public String relatedClass;
    public String relatedMethod;

    public AnalyzerSearchQuery modId(String value) { this.modId = value; return this; }
    public AnalyzerSearchQuery modVersion(String value) { this.modVersion = value; return this; }
    public AnalyzerSearchQuery entityType(String value) { this.entityType = value; return this; }
    public AnalyzerSearchQuery targetEntityUuid(String value) { this.targetEntityUuid = value; return this; }
    public AnalyzerSearchQuery classification(String value) { this.classification = value; return this; }
    public AnalyzerSearchQuery tag(String value) { this.tag = value; return this; }
    public AnalyzerSearchQuery event(String value) { this.event = value; return this; }
    public AnalyzerSearchQuery api(String value) { this.api = value; return this; }
    public AnalyzerSearchQuery damageType(String value) { this.damageType = value; return this; }
    public AnalyzerSearchQuery evidenceLevel(String value) { this.evidenceLevel = value; return this; }
    public AnalyzerSearchQuery fromTimestamp(String value) { this.fromTimestamp = value; return this; }
    public AnalyzerSearchQuery toTimestamp(String value) { this.toTimestamp = value; return this; }
    public AnalyzerSearchQuery packageName(String value) { this.packageName = value; return this; }
    public AnalyzerSearchQuery publicClass(String value) { this.publicClass = value; return this; }
    public AnalyzerSearchQuery publicMethod(String value) { this.publicMethod = value; return this; }
    public AnalyzerSearchQuery relatedClass(String value) { this.relatedClass = value; return this; }
    public AnalyzerSearchQuery relatedMethod(String value) { this.relatedMethod = value; return this; }
}
