package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceAvatarEntity;
import org.joml.Matrix4f;

/**
 * Divine Aegis appearance: the Princess monumental tower's crystal-spire silhouette
 * counter-orbits behind the normal player model. Its chest armor is built from solid
 * faceted meshes and emissive inlays, with no image billboard attached to the torso.
 */
public final class DivineAegisPresenceRenderer {
    private static final ResourceLocation PLATE_WHITE = new ResourceLocation(AliceMOD.MODID,
            "textures/misc/divine_aegis_white.png");
    private static final float[][] TOWER_CRYSTAL = {
            {0.06F,0.88F,1.0F},{0.18F,0.42F,1.0F},{0.72F,0.12F,0.92F},
            {0.12F,0.96F,0.74F},{0.46F,0.18F,0.98F},{0.20F,0.62F,1.0F}
    };
    private static final float[][] AURA_COLORS = {
            {0.82F,0.72F,1.0F},{1.0F,0.78F,0.48F},{0.58F,0.88F,1.0F}
    };
    private static final float[] SPIRE_COS = {1.0F, 0.5F, -0.5F, -1.0F, -0.5F, 0.5F};
    private static final float[] SPIRE_SIN = {0.0F, 0.8660254F, 0.8660254F, 0.0F, -0.8660254F, -0.8660254F};

    private DivineAegisPresenceRenderer() { }

    public static void render(AliceAvatarEntity avatar, float partialTick, PoseStack poseStack,
                              MultiBufferSource buffers, int packedLight) {
        if (avatar == null) return;
        boolean divine = avatar.isDivineAegisAppearance();
        boolean chest = avatar.getItemBySlot(EquipmentSlot.CHEST).is(AliceMOD.NAMELESS_AEGIS_CHESTPLATE.get());
        if (!divine && !chest) return;
        renderBodyAttached(divine, chest, avatar.tickCount + partialTick, poseStack, buffers, packedLight);
    }

    public static void renderForPlayer(Player player, float partialTick, PoseStack poseStack,
                                       MultiBufferSource buffers, int packedLight) {
        if (player == null) return;
        boolean divine = ClientDivineAegisState.isActive(player.getUUID());
        boolean chest = player.getItemBySlot(EquipmentSlot.CHEST).is(AliceMOD.NAMELESS_AEGIS_CHESTPLATE.get());
        if (!divine && !chest) return;
        renderBodyAttached(divine, chest, player.tickCount + partialTick, poseStack, buffers, packedLight);
    }

    private static void renderBodyAttached(boolean divine, boolean chest, float age, PoseStack poseStack,
                                           MultiBufferSource buffers, int packedLight) {
        poseStack.pushPose();
        try {
            if (chest) renderChestplateArmor(poseStack, buffers, age, packedLight, divine);
            renderOrbitingTowerCrystals(poseStack, buffers, age, packedLight, divine ? 1.0F : 0.72F);
            if (divine) renderCelestialAura(poseStack, buffers, age);
        } finally {
            poseStack.popPose();
        }
    }

    /**
     * A real, body-attached faceted cuirass. It is built from separate beveled plates,
     * shoulder guards, a raised sternum gem, and inlaid energy seams. No concept-art
     * billboard or flat chest image is used.
     */
    private static void renderChestplateArmor(PoseStack pose, MultiBufferSource buffers, float age,
                                              int packedLight, boolean divine) {
        VertexConsumer armor = buffers.getBuffer(RenderType.entityCutoutNoCull(PLATE_WHITE));
        VertexConsumer glow = buffers.getBuffer(RenderType.lightning());
        Matrix4f m = pose.last().pose();
        float pulse = 0.84F + 0.12F * (float)Math.sin(age * 0.075F);

        // Shadowed inner cuirass and bevelled outer rim.
        solidQuad(armor,m, -0.315F,0.79F,-0.135F, 0.315F,0.79F,-0.135F,
                0.292F,1.535F,-0.135F, -0.292F,1.535F,-0.135F, 0.035F,0.025F,0.105F,0.98F,packedLight);
        solidQuad(armor,m, -0.345F,0.84F,-0.155F, -0.295F,0.82F,-0.155F,
                -0.275F,1.52F,-0.155F, -0.322F,1.48F,-0.155F, 0.52F,0.43F,0.78F,0.94F,packedLight);
        solidQuad(armor,m, 0.295F,0.82F,-0.155F, 0.345F,0.84F,-0.155F,
                0.322F,1.48F,-0.155F, 0.275F,1.52F,-0.155F, 0.52F,0.43F,0.78F,0.94F,packedLight);

        // Raised pectoral plates: cool silver ceramic above deep violet obsidian.
        solidTri(armor,m,-0.285F,1.46F,-0.178F,-0.055F,1.52F,-0.190F,-0.095F,1.20F,-0.205F,
                0.80F,0.82F,1.0F,0.96F,packedLight);
        solidTri(armor,m,0.285F,1.46F,-0.178F,0.055F,1.52F,-0.190F,0.095F,1.20F,-0.205F,
                0.80F,0.82F,1.0F,0.96F,packedLight);
        solidTri(armor,m,-0.285F,1.46F,-0.181F,-0.095F,1.20F,-0.208F,-0.275F,1.08F,-0.188F,
                0.18F,0.10F,0.34F,0.98F,packedLight);
        solidTri(armor,m,0.285F,1.46F,-0.181F,0.095F,1.20F,-0.208F,0.275F,1.08F,-0.188F,
                0.18F,0.10F,0.34F,0.98F,packedLight);

        // Waist plates interlock as a sharp royal V instead of a flat printed panel.
        solidTri(armor,m,-0.275F,1.08F,-0.188F,0.0F,1.22F,-0.226F,0.0F,0.82F,-0.218F,
                0.38F,0.22F,0.58F,0.98F,packedLight);
        solidTri(armor,m,0.275F,1.08F,-0.188F,0.0F,1.22F,-0.226F,0.0F,0.82F,-0.218F,
                0.12F,0.08F,0.25F,0.98F,packedLight);
        solidTri(armor,m,-0.225F,0.91F,-0.205F,0.0F,0.79F,-0.235F,0.0F,1.03F,-0.235F,
                0.72F,0.66F,0.92F,0.90F,packedLight);
        solidTri(armor,m,0.225F,0.91F,-0.205F,0.0F,0.79F,-0.235F,0.0F,1.03F,-0.235F,
                0.46F,0.35F,0.70F,0.96F,packedLight);

        // Short angular pauldrons, shaped as volumetric layered plates rather than wings.
        solidTri(armor,m,-0.27F,1.49F,-0.13F,-0.48F,1.58F,-0.095F,-0.43F,1.34F,-0.16F,
                0.74F,0.78F,0.98F,0.98F,packedLight);
        solidTri(armor,m,-0.48F,1.58F,-0.095F,-0.38F,1.65F,-0.04F,-0.43F,1.34F,-0.16F,
                0.22F,0.15F,0.42F,0.98F,packedLight);
        solidTri(armor,m,0.27F,1.49F,-0.13F,0.48F,1.58F,-0.095F,0.43F,1.34F,-0.16F,
                0.74F,0.78F,0.98F,0.98F,packedLight);
        solidTri(armor,m,0.48F,1.58F,-0.095F,0.38F,1.65F,-0.04F,0.43F,1.34F,-0.16F,
                0.22F,0.15F,0.42F,0.98F,packedLight);

        // Central raised crystal setting and its three glass facets.
        solidTri(armor,m,0.0F,1.55F,-0.235F,-0.135F,1.31F,-0.215F,0.0F,1.08F,-0.248F,
                0.47F,0.12F,0.86F,1.0F,packedLight);
        solidTri(armor,m,0.0F,1.55F,-0.235F,0.135F,1.31F,-0.215F,0.0F,1.08F,-0.248F,
                0.18F,0.54F,0.98F,1.0F,packedLight);
        solidTri(armor,m,-0.135F,1.31F,-0.215F,0.0F,1.08F,-0.248F,0.0F,1.30F,-0.275F,
                0.66F,0.24F,1.0F,0.96F,packedLight);
        solidTri(armor,m,0.135F,1.31F,-0.215F,0.0F,1.08F,-0.248F,0.0F,1.30F,-0.275F,
                0.20F,0.82F,1.0F,0.98F,packedLight);

        // Thin luminous inlays follow the actual plate seams.
        float seam = 0.45F * pulse;
        line(glow,m,-0.28F,1.47F,-0.206F,-0.10F,1.20F,-0.238F,0.48F,0.86F,1.0F,seam);
        line(glow,m,0.28F,1.47F,-0.206F,0.10F,1.20F,-0.238F,0.48F,0.86F,1.0F,seam);
        line(glow,m,-0.22F,0.92F,-0.235F,0.0F,0.80F,-0.260F,0.76F,0.34F,1.0F,0.52F);
        line(glow,m,0.22F,0.92F,-0.235F,0.0F,0.80F,-0.260F,0.76F,0.34F,1.0F,0.52F);
        line(glow,m,0.0F,1.53F,-0.265F,0.0F,1.09F,-0.281F,0.66F,0.86F,1.0F,0.80F);

        // Four small engraved studs and a floating crown-like collar over the sternum.
        for (int side : new int[]{-1,1}) {
            float x=side*0.255F;
            solidTri(armor,m,x,1.45F,-0.218F,x-side*0.035F,1.39F,-0.224F,x+side*0.035F,1.39F,-0.224F,
                    0.78F,0.92F,1.0F,0.95F,packedLight);
            solidTri(armor,m,x*0.72F,1.02F,-0.238F,x*0.58F,0.96F,-0.244F,x*0.86F,0.96F,-0.244F,
                    0.64F,0.32F,1.0F,0.88F,packedLight);
        }
        if (divine) {
            // Additional gold filigree only in the awakened state.
            line(glow,m,-0.24F,1.56F,-0.195F,0.0F,1.63F,-0.19F,1.0F,0.78F,0.45F,0.56F);
            line(glow,m,0.24F,1.56F,-0.195F,0.0F,1.63F,-0.19F,1.0F,0.78F,0.45F,0.56F);
        }
    }

    private static void renderOrbitingTowerCrystals(PoseStack pose, MultiBufferSource buffers,
                                                    float age, int light, float strength) {
        VertexConsumer out = buffers.getBuffer(RenderType.lightning());
        Matrix4f matrix = pose.last().pose();
        final int count = 4;
        for (int i = 0; i < count; i++) {
            float direction = (i & 1) == 0 ? 1.0F : -1.0F;
            float angle = age * (0.034F + i * 0.0025F) * direction + i * (float)Math.PI * 2.0F / count;
            // Spread the four orbiting spires farther from the shoulders so the
            // chestplate's satellites read as a wide, independent orbit around the wearer.
            float radius = 0.82F + (i % 2) * 0.14F;
            float x = (float)Math.cos(angle) * radius;
            float z = 0.30F + (float)Math.sin(angle) * 0.28F;
            float y = 1.20F + (float)Math.sin(angle * 1.25F + i * 0.7F) * 0.31F;
            float size = (0.13F + (i % 2) * 0.035F) * strength;
            float height = (0.70F + (i % 3) * 0.11F) * strength;
            drawCrystalSpire(out, matrix, x, y, z, size, height, angle + age * 0.018F, TOWER_CRYSTAL,
                    0.62F + 0.25F * (float)Math.sin(age * 0.045F + i));
        }
        // A narrow rotating halo ties the four shards into one coherent royal orbit.
        drawEllipseRing(out, matrix, 0.0F, 1.18F, 0.43F, 0.84F, age * 0.013F,
                0.48F, 0.70F, 1.0F, 0.34F * strength);
    }

    /** A gold-white celestial corona, visually distinct from the blade's digital-erasure effect. */
    private static void renderCelestialAura(PoseStack pose, MultiBufferSource buffers, float age) {
        VertexConsumer out = buffers.getBuffer(RenderType.lightning());
        Matrix4f matrix = pose.last().pose();
        drawEllipseRing(out,matrix,0.0F,0.35F,0.27F,0.47F,age*0.024F,1.0F,0.78F,0.48F,0.44F);
        drawEllipseRing(out,matrix,0.0F,1.08F,0.31F,0.53F,-age*0.019F,0.65F,0.82F,1.0F,0.35F);
        drawEllipseRing(out,matrix,0.0F,1.72F,0.20F,0.43F,age*0.031F,0.86F,0.72F,1.0F,0.31F);
        for (int i = 0; i < 6; i++) {
            float a = age * 0.017F + i * (float)Math.PI / 3.0F;
            float x = (float)Math.cos(a) * 0.44F;
            float z = (float)Math.sin(a) * 0.27F;
            float y0 = 0.28F + (i % 3) * 0.17F;
            float y1 = 1.48F + (i % 2) * 0.12F;
            float[] c = AURA_COLORS[i % AURA_COLORS.length];
            line(out,pose.last().pose(),x,y0,z,x*0.68F,y1,z*0.68F,c[0],c[1],c[2],0.32F);
        }
    }

    private static void drawCrystalSpire(VertexConsumer out, Matrix4f m, float x, float y, float z,
                                         float radius, float height, float rotation, float[][] colors, float alpha) {
        final int sides = 6;
        float y0 = y - height * 0.48F, y1 = y - height * 0.26F, y2 = y + height * 0.13F;
        float tipY = y + height * 0.58F;
        float r0 = radius * 0.60F, r1 = radius, r2 = radius * 0.72F;
        float cr = (float)Math.cos(rotation), sr = (float)Math.sin(rotation);
        for (int side = 0; side < sides; side++) {
            int next = (side + 1) % sides;
            float c0 = cr*SPIRE_COS[side]-sr*SPIRE_SIN[side];
            float s0 = sr*SPIRE_COS[side]+cr*SPIRE_SIN[side];
            float c1 = cr*SPIRE_COS[next]-sr*SPIRE_SIN[next];
            float s1 = sr*SPIRE_COS[next]+cr*SPIRE_SIN[next];
            float x00=x+c0*r0,z00=z+s0*r0,x01=x+c1*r0,z01=z+s1*r0;
            float x10=x+c0*r1,z10=z+s0*r1,x11=x+c1*r1,z11=z+s1*r1;
            float x20=x+c0*r2,z20=z+s0*r2,x21=x+c1*r2,z21=z+s1*r2;
            float[] c=colors[side%colors.length], d=colors[(side+2)%colors.length];
            tri(out,m,x00,y0,z00,x01,y0,z01,x,tipY,z,c[0],c[1],c[2],alpha);
            quad(out,m,x00,y0,z00,x01,y0,z01,x11,y1,z11,x10,y1,z10,d[0],d[1],d[2],alpha*0.82F);
            quad(out,m,x10,y1,z10,x11,y1,z11,x21,y2,z21,x20,y2,z20,c[0],c[1],c[2],alpha*0.90F);
            tri(out,m,x20,y2,z20,x21,y2,z21,x,tipY,z,c[0],c[1],c[2],alpha);
        }
    }

    private static void drawEllipseRing(VertexConsumer out, Matrix4f m, float cx, float y, float rz,
                                        float rx, float rotation, float r, float g, float b, float alpha) {
        final int segments=36;
        float cr=(float)Math.cos(rotation), sr=(float)Math.sin(rotation);
        for(int i=0;i<segments;i++){
            double a0=i*Math.PI*2.0D/segments, a1=(i+1)*Math.PI*2.0D/segments;
            float x0=(float)Math.cos(a0)*rx, z0=(float)Math.sin(a0)*rz;
            float x1=(float)Math.cos(a1)*rx, z1=(float)Math.sin(a1)*rz;
            float rx0=cr*x0-sr*z0, rz0=sr*x0+cr*z0;
            float rx1=cr*x1-sr*z1, rz1=sr*x1+cr*z1;
            float nx0=cx+rx0, nz0=0.18F+rz0;
            float nx1=cx+rx1, nz1=0.18F+rz1;
            float tx0=cx+(rx0*1.02F), tz0=0.18F+(rz0*1.02F);
            float tx1=cx+(rx1*1.02F), tz1=0.18F+(rz1*1.02F);
            quad(out,m,nx0,y-0.012F,nz0,tx0,y-0.012F,tz0,tx1,y+0.012F,tz1,nx1,y+0.012F,nz1,r,g,b,alpha);
        }
    }

    private static void line(VertexConsumer out, Matrix4f m, float ax,float ay,float az,
                             float bx,float by,float bz,float r,float g,float b,float a) {
        float dx=bx-ax, dy=by-ay, dz=bz-az;
        float length=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(length<1.0E-5F)return;
        float nx=-dz/length*0.012F, nz=dx/length*0.012F;
        quad(out,m,ax-nx,ay,az-nz,ax+nx,ay,az+nz,bx+nx,by,bz+nz,bx-nx,by,bz-nz,r,g,b,a);
    }

    private static void solidTri(VertexConsumer out, Matrix4f m,
                                 float ax,float ay,float az,float bx,float by,float bz,float cx,float cy,float cz,
                                 float r,float g,float b,float a,int light) {
        solidVertex(out,m,ax,ay,az,r,g,b,a,light);
        solidVertex(out,m,bx,by,bz,r,g,b,a,light);
        solidVertex(out,m,cx,cy,cz,r,g,b,a,light);
    }
    private static void solidQuad(VertexConsumer out, Matrix4f m,
                                  float ax,float ay,float az,float bx,float by,float bz,
                                  float cx,float cy,float cz,float dx,float dy,float dz,
                                  float r,float g,float b,float a,int light) {
        solidTri(out,m,ax,ay,az,bx,by,bz,cx,cy,cz,r,g,b,a,light);
        solidTri(out,m,ax,ay,az,cx,cy,cz,dx,dy,dz,r,g,b,a,light);
    }
    private static void solidVertex(VertexConsumer out, Matrix4f m,float x,float y,float z,
                                    float r,float g,float b,float a,int light) {
        out.vertex(m,x,y,z).color(r,g,b,a).uv(0.5F,0.5F)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(0.0F,0.0F,-1.0F).endVertex();
    }

    private static void tri(VertexConsumer out, Matrix4f m,float ax,float ay,float az,
                            float bx,float by,float bz,float cx,float cy,float cz,
                            float r,float g,float b,float a) {
        colorVertex(out,m,ax,ay,az,r,g,b,a); colorVertex(out,m,bx,by,bz,r,g,b,a); colorVertex(out,m,cx,cy,cz,r,g,b,a);
    }
    private static void quad(VertexConsumer out, Matrix4f m,float ax,float ay,float az,
                             float bx,float by,float bz,float cx,float cy,float cz,float dx,float dy,float dz,
                             float r,float g,float b,float a) {
        tri(out,m,ax,ay,az,bx,by,bz,cx,cy,cz,r,g,b,a); tri(out,m,ax,ay,az,cx,cy,cz,dx,dy,dz,r,g,b,a);
    }
    private static void colorVertex(VertexConsumer out, Matrix4f m,float x,float y,float z,
                                    float r,float g,float b,float a) {
        out.vertex(m,x,y,z).color(r,g,b,a).endVertex();
    }
    private static void vertex(VertexConsumer out, Matrix4f m,float x,float y,float z,
                               float u,float v,int light,float nx,float ny,float nz) {
        out.vertex(m,x,y,z).color(255,255,255,255).uv(u,v).overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(LightTexture.FULL_BRIGHT).normal(nx,ny,nz).endVertex();
    }
}
