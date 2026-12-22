package net.teramods.alicemod.block;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/** Temporary, emissive matter created by the Nameless Princess' reconstruction field. */
public final class PrincessMatterBlock extends Block {
    public PrincessMatterBlock() {
        super(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_PURPLE)
                .strength(5.0F, 1200.0F).lightLevel(state -> 9)
                .requiresCorrectToolForDrops().noOcclusion());
    }
}
