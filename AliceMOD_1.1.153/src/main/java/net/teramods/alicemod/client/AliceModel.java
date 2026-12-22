package net.teramods.alicemod.client;

import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceEntity;
import software.bernie.geckolib.model.GeoModel;
import net.minecraft.client.Minecraft;
import net.teramods.alicemod.util.AliceSummonDiagnostics;

public class AliceModel extends GeoModel<AliceEntity> {
    private static final ResourceLocation GEO = new ResourceLocation(AliceMOD.MODID, "geo/alice.geo.json");
    private static final ResourceLocation NORMAL = new ResourceLocation(AliceMOD.MODID, "textures/entity/alice.png");
    private static final ResourceLocation HAPPY = new ResourceLocation(AliceMOD.MODID, "textures/entity/alice_happy.png");
    private static final ResourceLocation ANIM = new ResourceLocation(AliceMOD.MODID, "animations/alice.animation.json");
    @Override public ResourceLocation getModelResource(AliceEntity animatable) {
        logResourcesOnce(animatable);
        return GEO;
    }
    @Override public ResourceLocation getTextureResource(AliceEntity animatable) { return animatable.isHappy() ? HAPPY : NORMAL; }
    @Override public ResourceLocation getAnimationResource(AliceEntity animatable) { return ANIM; }

    private static final java.util.Set<java.util.UUID> LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static void logResourcesOnce(AliceEntity entity) {
        if (!AliceSummonDiagnostics.isEnabled()) return;
        if (!LOGGED.add(entity.getUUID())) return;
        try {
            var manager = Minecraft.getInstance().getResourceManager();
            ResourceLocation texture = entity.isHappy() ? HAPPY : NORMAL;
            AliceSummonDiagnostics.log("CLIENT_MODEL_RESOURCE_CHECK",
                    "entity=" + AliceSummonDiagnostics.shortId(entity.getUUID())
                            + " geo=" + GEO + " geoPresent=" + manager.getResource(GEO).isPresent()
                            + " selectedTexture=" + texture + " selectedTexturePresent=" + manager.getResource(texture).isPresent()
                            + " normalTexture=" + NORMAL + " normalTexturePresent=" + manager.getResource(NORMAL).isPresent()
                            + " happyTexture=" + HAPPY + " happyTexturePresent=" + manager.getResource(HAPPY).isPresent()
                            + " animation=" + ANIM + " animationPresent=" + manager.getResource(ANIM).isPresent());
        } catch (RuntimeException | Error exception) {
            AliceSummonDiagnostics.exception("CLIENT_MODEL_RESOURCE_CHECK_FAILED",
                    "entity=" + AliceSummonDiagnostics.shortId(entity.getUUID()), exception);
        }
    }
}
