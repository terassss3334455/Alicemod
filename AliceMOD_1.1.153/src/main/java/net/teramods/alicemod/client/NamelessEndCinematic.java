package net.teramods.alicemod.client;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.teramods.alicemod.registry.NamelessEndSounds;

import java.util.UUID;

/**
 * A black-screen arrival ritual for the Nameless Princess. It starts only from the
 * server-persisted first-arrival projection pulse; later actor UUIDs and resummons
 * cannot replay it during the same world lifetime.
 */
@Mod.EventBusSubscriber(modid = "alicemod", bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class NamelessEndCinematic {
    private static final String PRINCESS_CLASS = "net.teramods.alicemod.entity.NamelessPrincessEntity";
    private static final String FIRST_LINE = "世界の終焉の時が来てしまった。";
    private static final String FINAL_LINE = "虚無に還る運命のみ受け入れ絶望しろ";

    private static final long BLACK_FADE_IN_END = 12L;
    private static final long FIRST_LINE_START = 18L;
    private static final long FIRST_LINE_END = 70L;
    private static final long FINAL_LINE_START = 80L;
    // The last line is fully visible at tick 92; it remains for 80 ticks (4 seconds).
    private static final long CLEAR_START = 172L;
    private static final long CLEAR_DURATION = 60L;
    private static final long CINEMATIC_END = CLEAR_START + CLEAR_DURATION;

    // The custom dark ritual composition remains for 48 seconds, then fades over three seconds.
    // The visual blackout itself clears much earlier, while the soundtrack carries the scene.
    private static final long MUSIC_FADE_START = 960L;
    private static final int MUSIC_FADE_TICKS = 60;
    private static final float MUSIC_VOLUME = 0.72F;

    private static UUID activeBoss;
    private static ClientPacketListener arrivalConnection;
    private static long startedAt = Long.MIN_VALUE;
    private static EndRitualLoop music;
    // Local cache for the current client world. The server SavedData flag is authoritative
    // across reloads; a new save receives its own first-arrival sequence.
    private static boolean arrivalCinematicPlayed;

    private NamelessEndCinematic() { }

    /** Called by the local model projection, with an explicit world-persisted first-summon flag. */
    public static void onPrincessSeen(Entity actor, boolean firstArrivalCinematic, long logicalAge) {
        if (actor == null || !actor.level().isClientSide
                || !PRINCESS_CLASS.equals(actor.getClass().getName())) return;
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener connection = mc.getConnection();
        if (connection == null) return;
        // A dimension change creates a new ClientLevel but keeps the same connection. Only
        // reset on a new world connection/disconnect so the intro cannot replay on dimension
        // travel; server SavedData still makes the first-summon decision authoritative.
        if (arrivalConnection != connection) {
            if (music != null) music.fadeOut(4);
            arrivalConnection = connection;
            activeBoss = null;
            startedAt = Long.MIN_VALUE;
            arrivalCinematicPlayed = false;
            music = null;
        }
        UUID id = actor.getUUID();
        if (id.equals(activeBoss)) {
            updateMusicFade(Math.max(0L, (Util.getMillis() - startedAt) / 50L));
            return;
        }
        if (!firstArrivalCinematic || arrivalCinematicPlayed) return;

        if (music != null) music.fadeOut(12);
        activeBoss = id;
        arrivalCinematicPlayed = true;
        // The projection carries the server Actor logical age. Start at its original age
        // instead of replaying the entire sequence for clients that begin watching late.
        startedAt = Util.getMillis() - Math.max(0L, logicalAge) * 50L;
        SoundEvent event = ForgeRegistries.SOUND_EVENTS.getValue(NamelessEndSounds.RITUAL_ID);
        if (event != null && mc.getSoundManager() != null) {
            music = new EndRitualLoop(event);
            mc.getSoundManager().play(music);
        } else {
            music = null;
        }
    }



    /** Start from a server-authoritative cue so the intro never depends on a rendered particle. */
    public static void startFromServer(UUID actorId, long logicalAge) {
        if (actorId == null || logicalAge < 0L) return;
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener connection = mc.getConnection();
        if (connection == null || mc.level == null || mc.player == null) return;
        if (arrivalConnection != connection) {
            if (music != null) music.fadeOut(4);
            arrivalConnection = connection;
            activeBoss = null;
            startedAt = Long.MIN_VALUE;
            arrivalCinematicPlayed = false;
            music = null;
        }
        if (arrivalCinematicPlayed) return;
        arrivalCinematicPlayed = true;
        activeBoss = actorId;
        startedAt = Util.getMillis() - Math.max(0L, logicalAge) * 50L;
        SoundEvent event = ForgeRegistries.SOUND_EVENTS.getValue(NamelessEndSounds.RITUAL_ID);
        if (event != null && mc.getSoundManager() != null) {
            music = new EndRitualLoop(event);
            mc.getSoundManager().play(music);
        }
    }

    /** True while the arrival sequence owns the entire GUI presentation layer. */
    public static boolean isPresentationActive() {
        if (startedAt == Long.MIN_VALUE) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return false;
        long age = Math.max(0L, (Util.getMillis() - startedAt) / 50L);
        return age < CINEMATIC_END;
    }

    /** Clears client-only state on disconnect; the next world connection gets its own intro. */
    public static void clearClientState() {
        if (music != null) music.fadeOut(4);
        music = null;
        activeBoss = null;
        arrivalConnection = null;
        startedAt = Long.MIN_VALUE;
        arrivalCinematicPlayed = false;
    }

    private static void updateMusicFade(long age) {
        if (music != null && age >= MUSIC_FADE_START) music.fadeOut(MUSIC_FADE_TICKS);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void renderBlackArrival(RenderGuiEvent.Post event) {
        if (startedAt == Long.MIN_VALUE) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        double age = (Util.getMillis() - startedAt) / 50.0D + event.getPartialTick();
        if (age < 0.0D) return;
        updateMusicFade((long) age);

        if (age >= CINEMATIC_END) {
            // Keep the start time and completed UUID. This prevents the still-living
            // summoned entity from restarting the overlay and preserves the soundtrack
            // clock so the loop can fade at its scheduled endpoint.
            return;
        }

        float blackAlpha;
        if (age < BLACK_FADE_IN_END) {
            blackAlpha = (float) (age / BLACK_FADE_IN_END);
        } else if (age < CLEAR_START) {
            blackAlpha = 1.0F;
        } else {
            blackAlpha = 1.0F - (float) ((age - CLEAR_START) / CLEAR_DURATION);
        }
        blackAlpha = Mth.clamp(blackAlpha, 0.0F, 1.0F);
        if (blackAlpha <= 0.001F) return;

        GuiGraphics graphics = event.getGuiGraphics();
        int alpha = Mth.clamp(Math.round(blackAlpha * 255.0F), 0, 255);
        int width = event.getWindow().getGuiScaledWidth();
        int height = event.getWindow().getGuiScaledHeight();
        graphics.fill(0, 0, width, height, alpha << 24);
        drawArrivalSigil(graphics, mc, width, height, age, blackAlpha);

        String message = null;
        float textAlpha = 0.0F;
        if (age >= FIRST_LINE_START && age < FIRST_LINE_END) {
            message = FIRST_LINE;
            textAlpha = Math.min((float) ((age - FIRST_LINE_START) / 8.0D),
                    (float) ((FIRST_LINE_END - age) / 8.0D));
        } else if (age >= FINAL_LINE_START && age < CLEAR_START) {
            message = FINAL_LINE;
            textAlpha = Math.min(1.0F, (float) ((age - FINAL_LINE_START) / 12.0D));
        }
        if (message != null) {
            textAlpha = Mth.clamp(textAlpha, 0.0F, 1.0F) * blackAlpha;
            drawBloodMessage(graphics, mc, message, textAlpha, age);
        }
    }


    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hideScreenUiDuringArrival(ScreenEvent.Render.Pre event) {
        if (isPresentationActive() && event.isCancelable()) event.setCanceled(true);
    }

    private static void drawArrivalSigil(GuiGraphics g, Minecraft mc, int width, int height,
                                         double age, float alpha) {
        float pulse = 0.72F + 0.28F * (float)Math.sin(age * 0.11D);
        int cx = width / 2, cy = height / 2;
        int cyan = (Mth.clamp((int)(alpha * pulse * 175.0F), 0, 255) << 24) | 0x002CCFFF;
        int violet = (Mth.clamp((int)(alpha * pulse * 140.0F), 0, 255) << 24) | 0x008D4DFF;
        int blood = (Mth.clamp((int)(alpha * pulse * 100.0F), 0, 255) << 24) | 0x00C40B23;
        int size = Math.min(width, height) / 3;
        int rotation = (int)(age * 1.35D) % 360;
        // Rotating nested diamond frames, drawn as thin luminous rectangles.
        drawDiamond(g, cx, cy, size, rotation, cyan, 1);
        drawDiamond(g, cx, cy, size * 0.72F, -rotation * 1.7F, violet, 1);
        drawDiamond(g, cx, cy, size * 0.44F, rotation * 2.1F, blood, 1);
        // Data rails and scan cuts travel around the ritual perimeter.
        int rails = Math.max(12, width / 42);
        for (int i = 0; i < rails; i++) {
            double phase = age * 0.17D + i * (Math.PI * 2.0D / rails);
            int x = cx + (int)(Math.cos(phase) * size * 0.84D);
            int y = cy + (int)(Math.sin(phase * 1.07D) * size * 0.84D);
            int h = 3 + (int)(3.0D * (0.5D + 0.5D * Math.sin(age * 0.21D + i)));
            g.fill(x - 1, y - h, x + 2, y + h, (i % 3 == 0) ? violet : cyan);
        }
        for (int i = 0; i < 9; i++) {
            double n = hash(i, (int)(age / 2.0D));
            int y = (int)(n * height);
            int x = (int)(hash(i + 31, (int)age) * width * 0.78D);
            int w = 10 + (int)(hash(i + 91, (int)(age * 0.5D)) * width * 0.18D);
            g.fill(x, y, Math.min(width, x + w), y + 1, i % 2 == 0 ? cyan : blood);
        }
        if (alpha > 0.5F) {
            drawCentered(mc, g, "— SOVEREIGN DOMAIN / FIRST ARRIVAL —", cy - size / 2 - 14,
                    Math.min(0xFFFFFFFF, ((int)(alpha * 215.0F) << 24) | 0x00B9EEFF), 0.82F);
            drawCentered(mc, g, "ALICEMOD  ·  WORLD ARCHIVE SEALED", cy + size / 2 + 11,
                    ((int)(alpha * 175.0F) << 24) | 0x009D7FFF, 0.72F);
        }
    }

    private static void drawDiamond(GuiGraphics g, int cx, int cy, float radius,
                                    float degrees, int color, int thickness) {
        double a = Math.toRadians(degrees);
        float c = (float)Math.cos(a), sn = (float)Math.sin(a);
        float[][] pts = {{0,-radius},{radius,0},{0,radius},{-radius,0}};
        for (int i = 0; i < 4; i++) {
            float[] p1 = pts[i], p2 = pts[(i+1)%4];
            float x1 = p1[0]*c-p1[1]*sn, y1=p1[0]*sn+p1[1]*c;
            float x2 = p2[0]*c-p2[1]*sn, y2=p2[0]*sn+p2[1]*c;
            int steps = Math.max(1, (int)(Math.max(Math.abs(x2-x1), Math.abs(y2-y1)) / 5.0F));
            for (int step=0; step<=steps; step++) {
                float t=step/(float)steps;
                int x=Math.round(cx+x1+(x2-x1)*t), y=Math.round(cy+y1+(y2-y1)*t);
                g.fill(x-thickness,y-thickness,x+thickness+1,y+thickness+1,color);
            }
        }
    }

    private static void drawCentered(Minecraft mc, GuiGraphics graphics, String text, int y,
                                      int color, float scale) {
        graphics.pose().pushPose();
        graphics.pose().translate(graphics.guiWidth() / 2.0F, y, 0.0F);
        graphics.pose().scale(scale, scale, 1.0F);
        graphics.drawCenteredString(mc.font, text, 0, 0, color);
        graphics.pose().popPose();
    }

    private static double hash(int a, int b) {
        long h = (long)a * 0x9E3779B97F4A7C15L ^ (long)b * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 30; h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27; h *= 0x94D049BB133111EBL; h ^= h >>> 31;
        return (h >>> 11) * 0x1.0p-53;
    }

    private static void drawBloodMessage(GuiGraphics graphics, Minecraft mc,
                                         String message, float alpha, double age) {
        if (alpha <= 0.01F) return;
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        float flicker = 0.94F + 0.06F * (float) Math.sin(age * 0.23D);
        int a = Mth.clamp(Math.round(alpha * flicker * 255.0F), 0, 255);
        int primary = (a << 24) | 0x00E20B19;
        int glow = (Math.max(0, a / 3) << 24) | 0x00480008;
        Component text = Component.literal(message);
        int y = height / 2 - 5;

        float scale = Math.min(1.22F, (width * 0.86F) / Math.max(1, mc.font.width(text)));
        graphics.pose().pushPose();
        graphics.pose().translate(width / 2.0F, y, 0.0F);
        graphics.pose().scale(scale, scale, 1.0F);
        graphics.drawCenteredString(mc.font, text, -1, 0, glow);
        graphics.drawCenteredString(mc.font, text, 1, 0, glow);
        graphics.drawCenteredString(mc.font, text, 0, -1, glow);
        graphics.drawCenteredString(mc.font, text, 0, 1, glow);
        graphics.drawCenteredString(mc.font, text, 0, 0, primary);
        graphics.pose().popPose();
    }

    private static final class EndRitualLoop extends AbstractTickableSoundInstance {
        private int fadeRemaining = -1;
        private int fadeLength = MUSIC_FADE_TICKS;
        private boolean fadeRequested;

        private EndRitualLoop(SoundEvent sound) {
            super(sound, SoundSource.MUSIC, RandomSource.create());
            this.looping = true;
            this.delay = 0;
            this.volume = 0.0F;
            this.pitch = 1.0F;
            this.relative = true;
            this.attenuation = Attenuation.NONE;
        }

        private void fadeOut(int ticks) {
            if (fadeRequested) return;
            fadeRequested = true;
            fadeLength = Math.max(1, ticks);
            fadeRemaining = fadeLength;
        }

        @Override
        public void tick() {
            if (fadeRequested) {
                if (fadeRemaining <= 0) {
                    stop();
                    return;
                }
                volume = MUSIC_VOLUME * (fadeRemaining / (float) fadeLength);
                fadeRemaining--;
            } else if (volume < MUSIC_VOLUME) {
                volume = Math.min(MUSIC_VOLUME, volume + MUSIC_VOLUME / 48.0F);
            }
        }
    }
}
