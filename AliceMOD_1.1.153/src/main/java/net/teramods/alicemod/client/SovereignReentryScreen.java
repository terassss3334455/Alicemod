package net.teramods.alicemod.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.teramods.alicemod.sovereign.SovereignReentryPresentation;

/** Themed transition screen kept visible until the same save is fully reconnected. */
public final class SovereignReentryScreen extends Screen {
    private final SovereignReentryPresentation presentation;
    private Component status;
    private boolean failed;
    private int animationTick;

    public SovereignReentryScreen(SovereignReentryPresentation presentation) {
        super(Component.literal("AliceMOD - World Reconstruction"));
        this.presentation = presentation == null
                ? SovereignReentryPresentation.GENERIC : presentation;
        this.status = initialStatus();
    }

    private Component initialStatus() {
        return switch (this.presentation) {
            case PRINCESS -> Component.literal("王女の権能が世界構造を再編しています…");
            case SOVEREIGN_BLADE -> Component.literal("断絶された世界構造を再構成しています…");
            default -> Component.literal("世界構造を再構成しています…");
        };
    }

    public void setStatus(Component status) {
        this.status = status == null ? initialStatus() : status;
    }

    public void setFailed(Component status) {
        this.failed = true;
        this.status = status == null
                ? Component.literal("世界の再構成を完了できませんでした。ログを確認してください。")
                : status;
    }

    public boolean isFailed() {
        return this.failed;
    }

    @Override
    public void tick() {
        super.tick();
        this.animationTick = (this.animationTick + 1) % 240;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int accent = accentColor();
        int glow = glowColor();
        graphics.fill(0, 0, this.width, this.height, backgroundColor());

        int centerX = this.width / 2;
        int centerY = this.height / 2;
        int panelLeft = centerX - 184;
        int panelTop = centerY - 82;
        graphics.fill(panelLeft - 1, panelTop - 1, centerX + 185, centerY + 84, 0xAA000000);
        graphics.fill(panelLeft, panelTop, centerX + 184, centerY + 82, panelColor());
        graphics.fill(panelLeft, panelTop, centerX + 184, panelTop + 2, accent);
        graphics.fill(panelLeft, centerY + 79, centerX + 184, centerY + 82, glow);

        graphics.drawCenteredString(this.font, emblem(), centerX, centerY - 57, accent);
        graphics.drawCenteredString(this.font, headline(), centerX, centerY - 31, 0xFFFFFFFF);
        graphics.drawCenteredString(this.font, subheading(), centerX, centerY - 10, 0xFFB9C4D3);
        graphics.drawCenteredString(this.font, this.status, centerX, centerY + 18,
                this.failed ? 0xFFFF9292 : 0xFFE4EAF3);

        int barLeft = centerX - 128;
        int barTop = centerY + 48;
        graphics.fill(barLeft, barTop, barLeft + 256, barTop + 5, 0xFF202838);
        if (!this.failed) {
            int phase = this.animationTick;
            int segment = phase <= 120 ? phase : 240 - phase;
            int left = barLeft + Math.min(246, segment * 2);
            graphics.fill(left, barTop, Math.min(barLeft + 256, left + 48), barTop + 5, accent);
            graphics.fill(left + 7, barTop, Math.min(barLeft + 256, left + 41), barTop + 5, glow);
        }
        graphics.drawCenteredString(this.font, footer(), centerX, centerY + 62, 0xFF78869A);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private int accentColor() {
        return switch (this.presentation) {
            case PRINCESS -> 0xFFC58BFF;
            case SOVEREIGN_BLADE -> 0xFFFFB46B;
            default -> 0xFF69D7FF;
        };
    }

    private int glowColor() {
        return switch (this.presentation) {
            case PRINCESS -> 0xFF7C55D9;
            case SOVEREIGN_BLADE -> 0xFFB84B47;
            default -> 0xFF328FBF;
        };
    }

    private int backgroundColor() {
        return switch (this.presentation) {
            case PRINCESS -> 0xFF100A1D;
            case SOVEREIGN_BLADE -> 0xFF160D0C;
            default -> 0xFF070B13;
        };
    }

    private int panelColor() {
        return switch (this.presentation) {
            case PRINCESS -> 0xFF21162E;
            case SOVEREIGN_BLADE -> 0xFF291915;
            default -> 0xFF101A2A;
        };
    }

    private Component emblem() {
        return switch (this.presentation) {
            case PRINCESS -> Component.literal("NAMELESS PRINCESS  //  WORLD AUTHORITY");
            case SOVEREIGN_BLADE -> Component.literal("SOVEREIGN BLADE  //  WORLD SEVERANCE");
            default -> Component.literal("ALICEMOD  //  WORLD SYSTEM");
        };
    }

    private Component headline() {
        return switch (this.presentation) {
            case PRINCESS -> Component.literal("王女の世界再構成中");
            case SOVEREIGN_BLADE -> Component.literal("主権剣の世界再構成中");
            default -> Component.literal("世界構造の再構成中");
        };
    }

    private Component subheading() {
        return switch (this.presentation) {
            case PRINCESS -> Component.literal("存在情報を再編し、王女の権能で世界を再定義しています");
            case SOVEREIGN_BLADE -> Component.literal("断絶処理を収束させ、世界の管理構造を再編しています");
            default -> Component.literal("同一セーブの世界構造を再初期化しています");
        };
    }

    private Component footer() {
        return switch (this.presentation) {
            case PRINCESS -> Component.literal("RECONSTRUCTION SEQUENCE  //  RECONNECTING");
            case SOVEREIGN_BLADE -> Component.literal("SEVERANCE COMPLETE  //  REBUILDING WORLD");
            default -> Component.literal("WORLD SESSION TRANSITION");
        };
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.failed && keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            this.minecraft.setScreen(new TitleScreen());
            return true;
        }
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
