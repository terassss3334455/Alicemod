package net.teramods.alicemod.uecs;

import net.teramods.alicemod.uecs.model.PresenceKind;
import net.teramods.alicemod.uecs.model.PresenceObservation;

/** Adapter is observational only. It must not mutate the subject it describes. */
public interface PresenceAdapter<T> {
    PresenceKind kind();
    boolean supports(Object subject);
    PresenceObservation observe(T subject, long serverTick);
}
