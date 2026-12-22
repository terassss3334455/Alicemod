package net.teramods.alicemod.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraftforge.entity.PartEntity;

/**
 * A non-saved, server/client-local hitbox attached to Binah.
 * The parent entity owns and positions every part from the model's geometry-derived bounds.
 */
public final class BinahPart extends PartEntity<BinahEntity> {
    private final int index;
    private final EntityDimensions dimensions;

    public BinahPart(BinahEntity parent, int index) {
        super(parent);
        this.index = index;
        this.dimensions = EntityDimensions.scalable(0.1F, 0.1F);
        this.noPhysics = true;
    }

    public int getIndex() {
        return index;
    }

    @Override
    protected void defineSynchedData() {
        // Parts mirror the parent; they have no independent synchronized state.
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        // Parts are reconstructed from the parent and are never serialized independently.
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        // Parts are reconstructed from the parent and are never serialized independently.
    }

    @Override
    public EntityDimensions getDimensions(Pose pose) {
        return dimensions;
    }

    @Override
    public boolean isPickable() {
        return getParent().isPartPickable(index);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        return getParent().hurtPart(index, source, amount);
    }

    @Override
    public boolean is(Entity entity) {
        return entity == getParent() || super.is(entity);
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }
}
