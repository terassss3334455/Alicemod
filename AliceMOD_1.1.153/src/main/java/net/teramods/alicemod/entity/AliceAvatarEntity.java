package net.teramods.alicemod.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.teramods.alicemod.util.AliceTransformationService;

import java.util.UUID;

/**
 * Non-physical server-side action controller for a transformed player.
 * It is not the visible avatar: the real player's render pass is replaced by AliceAvatarRenderer.
 * This controller is hidden, unpickable, non-colliding and only preserves AliceEntity skill logic.
 */
public final class AliceAvatarEntity extends AliceEntity {
    private static final String OWNER_KEY = "AliceAvatarPlayer";
    private boolean divineAegisAppearance;
    /** Client-only switch allowing the dispatcher to render this otherwise-hidden avatar proxy. */
    private boolean actorRenderPass;

    public AliceAvatarEntity(EntityType<? extends AliceAvatarEntity> type, Level level) {
        super(type, level);
        setNoAi(true);
        setNoGravity(true);
        noPhysics = true;
        setInvulnerable(true);
        setPersistenceRequired();
        setBattleMode(true);
    }

    public void setAvatarOwner(UUID owner) {
        if (owner == null) getPersistentData().remove(OWNER_KEY);
        else getPersistentData().putUUID(OWNER_KEY, owner);
    }

    /** Client-only presentation flag used by the divine chestplate render proxy. */
    public void setDivineAegisAppearance(boolean active) { this.divineAegisAppearance = active; }
    public boolean isDivineAegisAppearance() { return divineAegisAppearance; }

    /** Render-only flag used by ClientSovereignPlayerActorRenderer; never persisted or synchronized. */
    public void setActorRenderPass(boolean active) { this.actorRenderPass = active; }
    public boolean isActorRenderPass() { return actorRenderPass; }

    public UUID getAvatarOwner() {
        return getPersistentData().hasUUID(OWNER_KEY) ? getPersistentData().getUUID(OWNER_KEY) : null;
    }

    public boolean isAvatarOwner(Player player) {
        UUID owner = getAvatarOwner();
        return player != null && owner != null && owner.equals(player.getUUID());
    }

    /**
     * The transformed player's view yaw/pitch is the single authoritative facing source.
     * AI/navigation and body-turn interpolation are intentionally not allowed to steer this controller.
     */
    public void syncFromOwner(ServerPlayer owner) {
        if (owner == null) return;
        setPos(owner.getX(), owner.getY(), owner.getZ());

        float viewYaw = owner.getYRot();
        float viewPitch = owner.getXRot();
        setYRot(viewYaw);
        setYBodyRot(viewYaw);
        setYHeadRot(viewYaw);
        setXRot(viewPitch);
        // Match previous rotations too; otherwise the renderer interpolates toward a stale
        // Mob body/head yaw for one frame and appears to fight the player's camera direction.
        this.yRotO = owner.yRotO;
        this.xRotO = owner.xRotO;
        this.yBodyRotO = owner.yRotO;
        this.yHeadRotO = owner.yRotO;

        setDeltaMovement(owner.getDeltaMovement());
        setOnGround(owner.onGround());
        setSprinting(owner.isSprinting());
        setShiftKeyDown(owner.isShiftKeyDown());
        setPose(owner.getPose());
        setLeftHanded(owner.getMainArm() == HumanoidArm.LEFT);
        setItemInHand(InteractionHand.MAIN_HAND, owner.getMainHandItem().copy());
        setItemInHand(InteractionHand.OFF_HAND, owner.getOffhandItem().copy());

        // This entity only executes player-requested Alice actions. It must never acquire
        // an autonomous target or let navigation turn its body away from the owner's view.
        setTarget(null);
        getNavigation().stop();
        setNoAi(true);
        setNoGravity(true);
        noPhysics = true;
        setInvulnerable(true);
    }

    @Override
    public void tick() {
        if (level().isClientSide || !(level() instanceof ServerLevel server)) {
            super.tick();
            return;
        }
        UUID ownerId = getAvatarOwner();
        if (ownerId == null) { discard(); return; }
        ServerPlayer owner = server.getServer().getPlayerList().getPlayer(ownerId);
        if (owner == null || !owner.isAlive() || !AliceTransformationService.isCurrentAvatar(owner, getUUID())) {
            discard();
            return;
        }
        if (owner.serverLevel() != server) {
            discard();
            AliceTransformationService.ensureAvatar(owner);
            return;
        }

        // Set the owner's exact look direction before AliceEntity processes any action tick
        // (EX/ranged muzzle and beam vectors use this entity's view vector).
        syncFromOwner(owner);
        super.tick();
        if (isAlive() && owner.isAlive() && owner.serverLevel() == server) {
            // AliceEntity/vanilla Mob tick may update body rotation; overwrite it after the tick
            // so no competing orientation survives into the next synchronized frame.
            syncFromOwner(owner);
        }
    }

    @Override public boolean isPushable() { return false; }
    @Override public boolean isEffectiveAi() { return false; }
    @Override public boolean canBeCollidedWith() { return false; }
    @Override public boolean isPickable() { return false; }
    @Override public boolean isAttackable() { return false; }
    @Override public float getPickRadius() { return 0.0F; }
    @Override public MobType getMobType() { return MobType.UNDEFINED; }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        UUID owner = getAvatarOwner();
        if (owner != null) tag.putUUID(OWNER_KEY, owner);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.hasUUID(OWNER_KEY)) setAvatarOwner(tag.getUUID(OWNER_KEY));
        setNoAi(true);
        setNoGravity(true);
        noPhysics = true;
        setInvulnerable(true);
    }
}
