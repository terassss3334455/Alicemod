package net.teramods.alicemod.compat.epicfight;

import net.teramods.alicemod.entity.AliceEntity;
import yesman.epicfight.api.animation.Animator;
import yesman.epicfight.api.animation.LivingMotions;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.gameasset.Animations;
import yesman.epicfight.world.capabilities.entitypatch.MobPatch;
import yesman.epicfight.world.damagesource.StunType;

/**
 * Epic Fight capability for Alice. Epic Fight owns hit-stop / stun state while
 * GeckoLib remains the visual renderer for Alice's custom rig.
 */
public final class AliceEpicFightPatch extends MobPatch<AliceEntity> {
    private long stunnedUntil;

    public AliceEpicFightPatch() {
        super();
    }

    /**
     * Epic Fight 20.14.x does not provide default living animations for a custom
     * MobPatch. ClientAnimator.postInit() immediately plays the IDLE motion, so
     * leaving this table empty causes a null animation and aborts client entity
     * creation when the spawn packet is handled.
     *
     * Alice keeps her GeckoLib renderer; these mappings initialize Epic Fight's
     * combat/state animator and provide safe fallback motions only.
     */
    @Override
    public void initAnimator(Animator animator) {
        super.initAnimator(animator);
        animator.addLivingAnimation(LivingMotions.IDLE, Animations.BIPED_IDLE);
        animator.addLivingAnimation(LivingMotions.WALK, Animations.BIPED_WALK);
        animator.addLivingAnimation(LivingMotions.RUN, Animations.BIPED_RUN);
        animator.addLivingAnimation(LivingMotions.CHASE, Animations.BIPED_RUN);
        animator.addLivingAnimation(LivingMotions.FALL, Animations.BIPED_FALL);
        animator.addLivingAnimation(LivingMotions.DEATH, Animations.BIPED_DEATH);
        animator.addLivingAnimation(LivingMotions.SIT, Animations.BIPED_SIT);
        animator.addLivingAnimation(LivingMotions.MOUNT, Animations.BIPED_MOUNT);
        animator.addLivingAnimation(LivingMotions.JUMP, Animations.BIPED_JUMP);
        animator.addLivingAnimation(LivingMotions.SLEEP, Animations.BIPED_SLEEPING);
        animator.addLivingAnimation(LivingMotions.AIM, Animations.BIPED_BOW_AIM);
        animator.addLivingAnimation(LivingMotions.SHOT, Animations.BIPED_BOW_SHOT);
        animator.addLivingAnimation(LivingMotions.DRINK, Animations.BIPED_DRINK);
        animator.addLivingAnimation(LivingMotions.EAT, Animations.BIPED_EAT);
    }

    @Override
    public void updateMotion(boolean considerInaction) {
        commonAggressiveMobUpdateMotion(considerInaction);
    }

    @Override
    public boolean applyStun(StunType stunType, float stunTime) {
        if (original == null || !original.isAlive() || stunType == StunType.NONE) return false;
        long duration = Math.max(1L, (long) Math.ceil(Math.max(0.05F, stunTime) * 20.0F));
        stunnedUntil = Math.max(stunnedUntil, original.level().getGameTime() + duration);
        // This sets Epic Fight's hurt state, stops movement and synchronizes its
        // short hit animation to tracking clients. Alice's GeckoLib renderer is
        // intentionally kept, but the Epic Fight combat state is fully updated.
        return super.applyStun(stunType, stunTime);
    }

    @Override
    public boolean isStunned() {
        return original != null && (original.level().getGameTime() < stunnedUntil || super.isStunned());
    }

    @Override
    public AssetAccessor<? extends StaticAnimation> getHitAnimation(StunType stunType) {
        return switch (stunType) {
            case NONE -> null;
            case LONG, NEUTRALIZE -> Animations.BIPED_HIT_LONG;
            case KNOCKDOWN -> Animations.BIPED_KNOCKDOWN;
            case FALL -> Animations.BIPED_LANDING;
            case SHORT, HOLD -> Animations.BIPED_HIT_SHORT;
        };
    }

    /** Epic Fight combat logic is active; the custom GeckoLib renderer stays visible. */
    @Override
    public boolean overrideRender() {
        return false;
    }

    public void clearStun() {
        stunnedUntil = 0L;
    }
}
