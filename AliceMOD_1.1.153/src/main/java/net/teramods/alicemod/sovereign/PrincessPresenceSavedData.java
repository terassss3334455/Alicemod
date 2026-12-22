package net.teramods.alicemod.sovereign;

import net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.LongTag;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.UUID;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Canonical, world-persistent state for the Nameless Princess.
 *
 * This record is deliberately NOT an Entity. The Princess exists as an independent
 * server-side Actor; her survival-boss durability is an explicit Actor encounter
 * value, not LivingEntity health or an Entity death/removal lifecycle. A custom
 * client particle projects her GeckoLib model. Removing render particles never
 * removes this record.
 */
public final class PrincessPresenceSavedData extends SavedData {
    private static final String DATA_NAME = "alicemod_nameless_princess_presence";

    private boolean present;
    private UUID actorId;
    private String dimension = "minecraft:overworld";
    private double x, y, z;
    private double domainOriginX, domainOriginY, domainOriginZ;
    private boolean domainOriginInitialized;
    private float yaw, pitch;
    private long logicalTick;
    private long stateVersion;
    private int action;
    private int actionTicks;
    private int introTicks;
    /** True only during the first-ever black-screen arrival for this world. */
    private boolean blackArrivalIntro;
    private boolean blackArrivalIntroConsumed;
    private int cooldown = 90;
    private int phase = 1;
    private int terrainCursor;
    private int projectileCursor;
    private UUID targetId;
    private final List<BlockPos> towerPositions = new ArrayList<>();
    private long nextTowerTick = 600L;
    /**
     * Survival encounter integrity. This is a bespoke Actor progression value,
     * not health, damage, a hitbox, or a Minecraft Entity lifecycle.
     */
    public static final long MAX_ENCOUNTER_INTEGRITY = 8_000_000L;
    private long encounterIntegrity = MAX_ENCOUNTER_INTEGRITY;
    private boolean defeated;
    private int defeatTicks;
    private UUID finalBlowPlayer;
    private static final int MAX_TOWERS = 20;
    private static final int MAX_ACTION = 11; // Includes Void Cascade, Gravity Well, and Null Lattice.

    private PrincessPresenceSavedData() { }

    private void markStateChanged() {
        if (stateVersion < Long.MAX_VALUE) stateVersion++;
        super.setDirty();
    }

    private boolean alicemod$blockedForeignMutation(String operation) {
        return SovereignActorIngressGate.shouldBlock("nameless-princess-presence-state", operation);
    }

    /** Records legitimate mutations immediately in AEGIS's in-memory authorization chain. */
    private void alicemod$acceptAegisMutation(String operation) {
        if (actorId != null) {
            net.teramods.alicemod.sovereign.aegis.SovereignAegisEngine.acceptAuthorizedMutation(this, operation);
        }
    }

    public static PrincessPresenceSavedData get(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld.getDataStorage().computeIfAbsent(
                PrincessPresenceSavedData::load, PrincessPresenceSavedData::new, DATA_NAME);
    }

    private static PrincessPresenceSavedData load(CompoundTag tag) {
        PrincessPresenceSavedData data = new PrincessPresenceSavedData();
        data.present = tag.getBoolean("Present");
        if (tag.hasUUID("ActorId")) data.actorId = tag.getUUID("ActorId");
        data.dimension = tag.contains("Dimension") ? tag.getString("Dimension") : "minecraft:overworld";
        data.x = finite(tag.getDouble("X"));
        data.y = finite(tag.getDouble("Y"));
        data.z = finite(tag.getDouble("Z"));
        data.domainOriginInitialized = tag.contains("DomainOriginX") && tag.contains("DomainOriginZ");
        data.domainOriginX = finite(tag.contains("DomainOriginX") ? tag.getDouble("DomainOriginX") : data.x);
        data.domainOriginY = finite(tag.contains("DomainOriginY") ? tag.getDouble("DomainOriginY") : data.y);
        data.domainOriginZ = finite(tag.contains("DomainOriginZ") ? tag.getDouble("DomainOriginZ") : data.z);
        if (!data.domainOriginInitialized) data.domainOriginInitialized = data.present;
        data.yaw = Float.isFinite(tag.getFloat("Yaw")) ? tag.getFloat("Yaw") : 0.0F;
        data.pitch = Float.isFinite(tag.getFloat("Pitch")) ? tag.getFloat("Pitch") : 0.0F;
        data.logicalTick = Math.max(0L, tag.getLong("LogicalTick"));
        data.stateVersion = Math.max(0L, tag.contains("StateVersion") ? tag.getLong("StateVersion") : data.logicalTick);
        data.action = clamp(tag.getInt("Action"), 0, MAX_ACTION);
        data.actionTicks = clamp(tag.getInt("ActionTicks"), 0, 10000);
        data.introTicks = clamp(tag.getInt("IntroTicks"), 0, 1200);
        data.blackArrivalIntro = tag.getBoolean("BlackArrivalIntro");
        data.blackArrivalIntroConsumed = tag.contains("BlackArrivalIntroConsumed")
                ? tag.getBoolean("BlackArrivalIntroConsumed")
                // Existing worlds already summoned the Princess if a logical clock or presence exists.
                : (data.present || data.logicalTick > 0L);
        data.cooldown = clamp(tag.getInt("Cooldown"), 0, 12000);
        data.phase = clamp(tag.getInt("Phase"), 1, 3);
        data.terrainCursor = Math.max(0, tag.getInt("TerrainCursor"));
        data.projectileCursor = Math.max(0, tag.getInt("ProjectileCursor"));
        if (tag.hasUUID("TargetId")) data.targetId = tag.getUUID("TargetId");
        data.nextTowerTick = Math.max(0L, tag.contains("NextTowerTick") ? tag.getLong("NextTowerTick") : 600L);
        data.encounterIntegrity = tag.contains("BossHealth")
                ? Math.max(0L, Math.min(MAX_ENCOUNTER_INTEGRITY, tag.getLong("BossHealth"))) : MAX_ENCOUNTER_INTEGRITY;
        data.defeated = tag.getBoolean("Defeated");
        data.defeatTicks = clamp(tag.getInt("DefeatTicks"), 0, 600);
        if (tag.hasUUID("FinalBlowPlayer")) data.finalBlowPlayer = tag.getUUID("FinalBlowPlayer");
        ListTag towers = tag.getList("TowerPositions", Tag.TAG_LONG);
        for (int i = 0; i < towers.size() && i < MAX_TOWERS; i++) {
            data.towerPositions.add(BlockPos.of(((LongTag) towers.get(i)).getAsLong()).immutable());
        }
        // A partially-written or legacy record is never interpreted as an Entity.
        if (data.actorId == null || ResourceLocation.tryParse(data.dimension) == null) data.present = false;
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag) {
        tag.putBoolean("Present", present);
        if (actorId != null) tag.putUUID("ActorId", actorId);
        tag.putString("Dimension", dimension);
        tag.putDouble("X", x); tag.putDouble("Y", y); tag.putDouble("Z", z);
        tag.putDouble("DomainOriginX", domainOriginX); tag.putDouble("DomainOriginY", domainOriginY); tag.putDouble("DomainOriginZ", domainOriginZ);
        tag.putFloat("Yaw", yaw); tag.putFloat("Pitch", pitch);
        tag.putLong("LogicalTick", logicalTick);
        tag.putLong("StateVersion", stateVersion);
        tag.putInt("Action", action); tag.putInt("ActionTicks", actionTicks); tag.putInt("IntroTicks", introTicks);
        tag.putBoolean("BlackArrivalIntro", blackArrivalIntro);
        tag.putBoolean("BlackArrivalIntroConsumed", blackArrivalIntroConsumed);
        tag.putInt("Cooldown", cooldown); tag.putInt("Phase", phase);
        tag.putInt("TerrainCursor", terrainCursor); tag.putInt("ProjectileCursor", projectileCursor);
        if (targetId != null) tag.putUUID("TargetId", targetId);
        tag.putLong("NextTowerTick", nextTowerTick);
        // Keep the legacy key so existing worlds retain their encounter progression.
        tag.putLong("BossHealth", encounterIntegrity);
        tag.putBoolean("Defeated", defeated);
        tag.putInt("DefeatTicks", defeatTicks);
        if (finalBlowPlayer != null) tag.putUUID("FinalBlowPlayer", finalBlowPlayer);
        ListTag towers = new ListTag();
        for (BlockPos pos : towerPositions) towers.add(LongTag.valueOf(pos.asLong()));
        tag.put("TowerPositions", towers);
        return tag;
    }

    /** Starts an independent Actor. No Entity is constructed or inserted into a level. */
    public boolean establish(ServerLevel level, double x, double y, double z, float yaw) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.establish")) return false;
        if (level == null || present) return false;
        this.present = true;
        this.actorId = UUID.randomUUID();
        this.dimension = level.dimension().location().toString();
        this.x = finite(x); this.y = finite(y); this.z = finite(z);
        this.domainOriginX = this.x; this.domainOriginY = this.y; this.domainOriginZ = this.z;
        this.domainOriginInitialized = true;
        this.yaw = Float.isFinite(yaw) ? yaw : 0.0F;
        this.pitch = 0.0F;
        this.logicalTick = 0L;
        this.action = 8; // Opening world-reconstruction sequence; not a health/death phase.
        this.actionTicks = 0;
        this.introTicks = 400;
        this.blackArrivalIntro = !this.blackArrivalIntroConsumed;
        if (this.blackArrivalIntro) this.blackArrivalIntroConsumed = true;
        this.cooldown = 0;
        this.phase = 1;
        this.terrainCursor = 0;
        this.projectileCursor = 0;
        this.targetId = null;
        this.towerPositions.clear();
        this.nextTowerTick = 600L;
        this.encounterIntegrity = MAX_ENCOUNTER_INTEGRITY;
        this.defeated = false;
        this.defeatTicks = 0;
        this.finalBlowPlayer = null;
        markStateChanged();
        alicemod$acceptAegisMutation("establish");
        return true;
    }

    /** Recover the Actor mirror from AliceMOD's independent pure-Java Actor store. */
    public void restoreFromExternalActor(net.teramods.alicemod.sovereign.actor.SovereignActorRuntime.Snapshot snapshot) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.restoreFromExternalActor")) return;
        if (snapshot == null || snapshot.presence() != net.teramods.alicemod.sovereign.actor.SovereignActorRuntime.Presence.PRESENT) return;
        if (net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.hasTrustedSnapshot()) {
            net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.State trusted =
                    net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.latestState();
            if (trusted == null || !trusted.present() || !trusted.actorId().equals(snapshot.id())) return;
        } else if (!net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.canUseLegacyActorBootstrap()) {
            return;
        }
        this.present = true;
        this.actorId = snapshot.id();
        this.dimension = snapshot.dimension();
        this.x = finite(snapshot.x()); this.y = finite(snapshot.y()); this.z = finite(snapshot.z());
        if (!this.domainOriginInitialized) {
            this.domainOriginX = this.x; this.domainOriginY = this.y; this.domainOriginZ = this.z;
            this.domainOriginInitialized = true;
        }
        this.yaw = Float.isFinite(snapshot.yaw()) ? snapshot.yaw() : 0.0F;
        this.pitch = Float.isFinite(snapshot.pitch()) ? snapshot.pitch() : 0.0F;
        this.logicalTick = Math.max(this.logicalTick, snapshot.worldTick());
        this.action = clamp(snapshot.action(), 0, MAX_ACTION);
        this.actionTicks = clamp(snapshot.actionTicks(), 0, 10000);
        this.introTicks = clamp(snapshot.introTicks(), 0, 1200);
        this.cooldown = clamp(snapshot.cooldown(), 0, 12000);
        this.phase = clamp(snapshot.phase(), 1, 3);
        this.terrainCursor = Math.max(0, snapshot.terrainCursor());
        this.projectileCursor = Math.max(0, snapshot.projectileCursor());
        this.targetId = snapshot.targetId();
        markStateChanged();
        if (!net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.hasTrustedSnapshot()) {
            alicemod$acceptAegisMutation("restoreFromExternalActor");
        }
    }

    /**
     * Restores a verified independent AEGIS snapshot only when this SavedData record has no prior Actor identity.
     * A known archived Actor ID is deliberately never overwritten or resurrected by this initial recovery path.
     */
    public boolean restoreFromAegis(net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.State state) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.restoreFromAegis")) return false;
        if (state == null || !state.present() || state.actorId() == null || present || actorId != null) return false;
        applyAegisState(state);
        return true;
    }

    /**
     * Repairs the live canonical record from a synchronized, checksummed AEGIS journal.
     * This is intentionally a separate entry point from initial recovery: only the AEGIS
     * engine calls it after validating a previously committed identity/transition. The
     * ingress gate rejects direct calls from foreign MOD code. This method never creates
     * an Entity and preserves the Princess's Actor-only combat model.
     */
    public boolean reconcileFromAegis(net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.State state) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.reconcileFromAegis")) return false;
        if (state == null || state.actorId() == null) return false;
        applyAegisState(state);
        return true;
    }

    private void applyAegisState(net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.State state) {
        this.present = state.present();
        this.actorId = state.actorId();
        this.dimension = state.dimension();
        this.x = finite(state.x()); this.y = finite(state.y()); this.z = finite(state.z());
        this.domainOriginX = finite(state.originX()); this.domainOriginY = finite(state.originY());
        this.domainOriginZ = finite(state.originZ());
        this.domainOriginInitialized = true;
        this.yaw = Float.isFinite(state.yaw()) ? state.yaw() : 0.0F;
        this.pitch = Float.isFinite(state.pitch()) ? state.pitch() : 0.0F;
        this.logicalTick = Math.max(0L, state.logicalTick());
        this.action = clamp(state.action(), 0, MAX_ACTION);
        this.actionTicks = clamp(state.actionTicks(), 0, 10000);
        this.introTicks = clamp(state.introTicks(), 0, 1200);
        this.cooldown = clamp(state.cooldown(), 0, 12000);
        this.phase = clamp(state.phase(), 1, 3);
        this.terrainCursor = Math.max(0, state.terrainCursor());
        this.projectileCursor = Math.max(0, state.projectileCursor());
        this.targetId = state.targetId();
        this.encounterIntegrity = Math.max(0L, Math.min(MAX_ENCOUNTER_INTEGRITY, state.encounterIntegrity()));
        this.defeated = state.defeated() || this.encounterIntegrity == 0L;
        this.defeatTicks = clamp(state.defeatTicks(), 0, 600);
        this.finalBlowPlayer = state.finalBlowPlayer();
        this.blackArrivalIntro = state.blackArrivalIntro();
        this.blackArrivalIntroConsumed = state.blackArrivalIntroConsumed();
        this.nextTowerTick = Math.max(0L, state.nextTowerTick());
        this.towerPositions.clear();
        for (long packed : state.towerPositions()) {
            if (this.towerPositions.size() >= MAX_TOWERS) break;
            this.towerPositions.add(BlockPos.of(packed).immutable());
        }
        markStateChanged();
    }

    /** Administrative suspension, not a defeat or death transition. */
    public boolean archive() {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.archive")) return false;
        if (!present) return false;
        present = false;
        targetId = null;
        towerPositions.clear();
        nextTowerTick = 0L;
        action = 0;
        actionTicks = 0;
        introTicks = 0;
        markStateChanged();
        alicemod$acceptAegisMutation("archive");
        return true;
    }

    /**
     * Applies a sovereign-blade impact to the bespoke Actor encounter progression.
     * The value is not Minecraft damage and never enters an Entity hurt pipeline.
     */
    public long applySovereignBladeImpact(long progress, UUID attacker) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.applySovereignBladeImpact")) return encounterIntegrity;
        if (!present || defeated || progress <= 0L) return encounterIntegrity;
        long previousIntegrity = encounterIntegrity;
        boolean previousDefeated = defeated;
        int previousDefeatTicks = defeatTicks;
        UUID previousFinalBlow = finalBlowPlayer;
        encounterIntegrity = Math.max(0L, encounterIntegrity - Math.min(MAX_ENCOUNTER_INTEGRITY, progress));
        if (attacker != null) finalBlowPlayer = attacker;
        if (encounterIntegrity <= 0L) {
            encounterIntegrity = 0L;
            defeated = true;
            defeatTicks = 0;
        }
        markStateChanged();
        boolean committed = net.teramods.alicemod.sovereign.aegis.SovereignAegisEngine
                .commitAuthorizedCombatImpact(this, previousIntegrity, "sovereign-blade-impact");
        if (!committed) {
            encounterIntegrity = previousIntegrity;
            defeated = previousDefeated;
            defeatTicks = previousDefeatTicks;
            finalBlowPlayer = previousFinalBlow;
            markStateChanged();
            return encounterIntegrity;
        }
        return encounterIntegrity;
    }

    public void advanceDefeatTick() {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.advanceDefeatTick")) return;
        if (defeated && defeatTicks < 600) {
            defeatTicks++;
            if ((defeatTicks % 5) == 0) markStateChanged();
            alicemod$acceptAegisMutation("advanceDefeatTick");
        }
    }

    public boolean isDefeated() { return defeated; }
    public long encounterIntegrity() { return encounterIntegrity; }
    public int defeatTicks() { return defeatTicks; }
    public UUID finalBlowPlayer() { return finalBlowPlayer; }

    public void advanceTick() {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.advanceTick")) return;
        logicalTick++;
        markStateChanged();
        alicemod$acceptAegisMutation("advanceTick");
    }
    public void setTransform(double x, double y, double z, float yaw, float pitch) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.setTransform")) return;
        this.x = finite(x); this.y = finite(y); this.z = finite(z);
        this.yaw = Float.isFinite(yaw) ? yaw : this.yaw;
        this.pitch = Float.isFinite(pitch) ? pitch : this.pitch;
        markStateChanged();
        alicemod$acceptAegisMutation("setTransform");
    }
    public void setAction(int action) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.setAction")) return;
        this.action = clamp(action, 0, MAX_ACTION); this.actionTicks = 0; markStateChanged();
        alicemod$acceptAegisMutation("setAction");
    }
    public void setActionTicks(int ticks) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.setActionTicks")) return;
        int next = clamp(ticks, 0, 10000);
        if (this.actionTicks != next) { this.actionTicks = next; markStateChanged(); }
        alicemod$acceptAegisMutation("setActionTicks");
    }
    public void setCooldown(int ticks) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.setCooldown")) return;
        int next = clamp(ticks, 0, 12000);
        if (this.cooldown != next) { this.cooldown = next; markStateChanged(); }
        alicemod$acceptAegisMutation("setCooldown");
    }
    public void setPhase(int phase) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.setPhase")) return;
        this.phase = clamp(phase, 1, 3); markStateChanged();
        alicemod$acceptAegisMutation("setPhase");
    }
    public void decrementCooldown() {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.decrementCooldown")) return;
        if (cooldown > 0) { cooldown--; markStateChanged(); alicemod$acceptAegisMutation("decrementCooldown"); }
    }
    /** Consume the one-shot client projection pulse after the first eligible viewer receives it. */
    public void consumeBlackArrivalIntroProjection() {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.consumeBlackArrivalIntroProjection")) return;
        if (!blackArrivalIntro) return;
        blackArrivalIntro = false;
        markStateChanged();
        alicemod$acceptAegisMutation("consumeBlackArrivalIntroProjection");
    }

    public void decrementIntroTicks() {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.decrementIntroTicks")) return;
        if (introTicks > 0) {
            introTicks--;
            // The visual sequence is client-timed. This flag is only a one-shot projection pulse.
            if (introTicks <= 168) blackArrivalIntro = false;
            markStateChanged();
            alicemod$acceptAegisMutation("decrementIntroTicks");
        }
    }
    public void setTerrainCursor(int cursor) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.setTerrainCursor")) return;
        int next = Math.max(0, cursor);
        if (terrainCursor != next) { terrainCursor = next; markStateChanged(); }
        alicemod$acceptAegisMutation("setTerrainCursor");
    }
    public void setProjectileCursor(int cursor) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.setProjectileCursor")) return;
        int next = Math.max(0, cursor);
        if (projectileCursor != next) { projectileCursor = next; markStateChanged(); }
        alicemod$acceptAegisMutation("setProjectileCursor");
    }
    public void setTargetId(UUID targetId) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.setTargetId")) return;
        if (!java.util.Objects.equals(this.targetId, targetId)) { this.targetId = targetId; markStateChanged(); }
        alicemod$acceptAegisMutation("setTargetId");
    }
    public void setPitch(float pitch) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.setPitch")) return;
        if (Float.isFinite(pitch)) {
            if (Float.compare(this.pitch, pitch) != 0) { this.pitch = pitch; markStateChanged(); }
            alicemod$acceptAegisMutation("setPitch");
        }
    }
    public void setYaw(float yaw) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.setYaw")) return;
        if (Float.isFinite(yaw)) {
            if (Float.compare(this.yaw, yaw) != 0) { this.yaw = yaw; markStateChanged(); }
            alicemod$acceptAegisMutation("setYaw");
        }
    }
    public void markDirtyNow() {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.markDirtyNow")) return;
        markStateChanged();
        alicemod$acceptAegisMutation("markDirtyNow");
    }

    public boolean isPresent() { return present; }
    public UUID actorId() { return actorId; }
    public String dimension() { return dimension; }
    public double x() { return x; }
    public double y() { return y; }
    public double z() { return z; }
    public double domainOriginX() { return domainOriginX; }
    public double domainOriginY() { return domainOriginY; }
    public double domainOriginZ() { return domainOriginZ; }
    public boolean hasDomainOrigin() { return domainOriginInitialized; }
    public float yaw() { return yaw; }
    public float pitch() { return pitch; }
    public long logicalTick() { return logicalTick; }
    public long stateVersion() { return stateVersion; }
    public int action() { return action; }
    public int actionTicks() { return actionTicks; }
    public int introTicks() { return introTicks; }
    public boolean blackArrivalIntro() { return blackArrivalIntro; }
    public boolean blackArrivalIntroConsumed() { return blackArrivalIntroConsumed; }
    public int cooldown() { return cooldown; }
    public int phase() { return phase; }
    public int terrainCursor() { return terrainCursor; }
    public int projectileCursor() { return projectileCursor; }
    public UUID targetId() { return targetId; }
    public List<BlockPos> towerPositions() { return Collections.unmodifiableList(towerPositions); }
    public long nextTowerTick() { return nextTowerTick; }
    public boolean registerTower(BlockPos pos) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.registerTower")) return false;
        if (pos == null || towerPositions.size() >= MAX_TOWERS || towerPositions.contains(pos)) return false;
        towerPositions.add(pos.immutable());
        nextTowerTick = logicalTick + 600L;
        markStateChanged();
        alicemod$acceptAegisMutation("registerTower");
        return true;
    }
    public void deferTowerSpawn(long ticks) {
        if (alicemod$blockedForeignMutation("PrincessPresenceSavedData.deferTowerSpawn")) return;
        nextTowerTick = logicalTick + Math.max(40L, Math.min(1200L, ticks));
        markStateChanged();
        alicemod$acceptAegisMutation("deferTowerSpawn");
    }

    /** Compatibility names used by the sovereign tower authority.
     * These delegate to the canonical persisted multi-tower state above; no
     * duplicate state is introduced and existing saved data remains unchanged.
     */
    public long nextSovereignTowerTick() { return nextTowerTick(); }

    /** Returns the most recently registered tower, or null when none exists. */
    public BlockPos sovereignTowerPosition() {
        return towerPositions.isEmpty() ? null : towerPositions.get(towerPositions.size() - 1);
    }

    public boolean registerSovereignTower(BlockPos pos) { return registerTower(pos); }

    public void deferSovereignTowerSpawn(long ticks) { deferTowerSpawn(ticks); }

    private static double finite(double value) { return Double.isFinite(value) ? value : 0.0D; }
    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
}
