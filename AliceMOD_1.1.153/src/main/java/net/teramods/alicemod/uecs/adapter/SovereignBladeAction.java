package net.teramods.alicemod.uecs.adapter;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/** Ephemeral action evidence passed from the existing server-authoritative sword logic. */
public record SovereignBladeAction(LivingEntity wielder, Entity target, String hand,
                                   String action, boolean digitalErasureStarted, int terrainBlocks) { }
