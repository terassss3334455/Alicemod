package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceAvatarEntity;
import software.bernie.geckolib.model.GeoModel;

/** Uses the owner's live 64x64 skin (including the outer skin layer) on a separate Geo rig. */
public final class AliceAvatarModel extends GeoModel<AliceAvatarEntity> {
    private static final ResourceLocation GEO = new ResourceLocation(AliceMOD.MODID, "geo/alice.geo.json");
    private static final ResourceLocation TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/alice.png");
    private static final ResourceLocation ANIMATION = new ResourceLocation(AliceMOD.MODID, "animations/alice.animation.json");
    private static final ResourceLocation DIVINE_GEO = new ResourceLocation(AliceMOD.MODID, "geo/divine_aegis_player.geo.json");
    private static final ResourceLocation DIVINE_ANIMATION = new ResourceLocation(AliceMOD.MODID, "animations/divine_aegis_player.animation.json");

    @Override public ResourceLocation getModelResource(AliceAvatarEntity entity) {
        return entity != null && entity.isDivineAegisAppearance() ? DIVINE_GEO : GEO;
    }

    @Override public ResourceLocation getTextureResource(AliceAvatarEntity entity) {
        if (entity != null && entity.isDivineAegisAppearance() && entity.getAvatarOwner() != null) {
            try {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level != null) {
                    Player owner = mc.level.getPlayerByUUID(entity.getAvatarOwner());
                    if (owner instanceof AbstractClientPlayer clientPlayer) return clientPlayer.getSkinTextureLocation();
                }
            } catch (RuntimeException | LinkageError ignored) { }
        }
        return TEXTURE;
    }

    @Override public ResourceLocation getAnimationResource(AliceAvatarEntity entity) {
        return entity != null && entity.isDivineAegisAppearance() ? DIVINE_ANIMATION : ANIMATION;
    }
}
