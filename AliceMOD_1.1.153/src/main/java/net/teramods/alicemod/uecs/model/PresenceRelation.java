package net.teramods.alicemod.uecs.model;

/** Only evidence-backed edges are stored. Unknown relationships are not inferred. */
public enum PresenceRelation {
    CREATED_BY,
    REGISTERED_WITH,
    UPDATED_BY,
    RENDERED_BY,
    PERSISTED_BY,
    REPLICATED_BY,
    DEPENDS_ON,
    REGENERATED_FROM,
    OBSERVED_WITH,
    ATTACKED,
    ACTIVATED,
    SEVERED,
    VERIFIED_BY,
    MANAGED_BY,
    REPLICATED_TO
}
