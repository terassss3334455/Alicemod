package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.menu.AliceTabletMenu;
import net.teramods.alicemod.network.AliceActionPacket;
import net.teramods.alicemod.network.NetworkHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Blue Archive-inspired, icon-led tablet terminal. All authoritative actions are sent to the server. */
public class AliceTabletScreen extends AbstractContainerScreen<AliceTabletMenu> {
    private static final int HOME = 0, STUDENT = 1, GACHA = 2, SHOP = 3, COMBAT = 4, DETAIL = 5;
    private static final int NAV_X = 9, NAV_Y = 39, NAV_W = 94, NAV_H = 23;
    private static final int CONTENT_X = 111, CONTENT_Y = 34, CONTENT_W = 320, CONTENT_H = 136;
    private static final int CYAN = 0xFF64DFFF;
    private static final int PALE = 0xFFD8F5FF;
    private static final int MUTED = 0xFF8DB3C8;
    private static final int GOLD = 0xFFFFD58A;
    private static final ResourceLocation ALICE_PREVIEW_TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/alice_preview.png");
    private static final int ALICE_PREVIEW_TEXTURE_WIDTH = 665;
    private static final int ALICE_PREVIEW_TEXTURE_HEIGHT = 535;

    private int page;
    private int lastShopRevision = -1;
    private boolean pageRebuildPending;
    private int focusedTerminalButton = -1;
    private final List<TerminalButton> terminalButtons = new ArrayList<>();
    private int diagnosticRenderFrames;
    private int diagnosticLastPage = -1;
    private int diagnosticLastButtonCount = -1;
    private int diagnosticLastHovered = Integer.MIN_VALUE;
    private boolean diagnosticBgLogged;

    public AliceTabletScreen(AliceTabletMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 440;
        imageHeight = 274;
        inventoryLabelY = 270;
        titleLabelX = 8;
        titleLabelY = 8;
        page = menu.getInitialPage();
        TabletDiagnostics.log("SCREEN_CONSTRUCTOR", "page=" + page + " image=" + imageWidth + "x" + imageHeight
                + " menuId=" + menu.containerId + " slots=" + menu.slots.size());
    }

    @Override protected void init() {
        TabletDiagnostics.log("SCREEN_INIT_BEGIN", TabletDiagnostics.environment(Minecraft.getInstance(), this)
                + " page=" + page + " left=" + leftPos + " top=" + topPos);
        super.init();
        // Do not construct a dummy AliceEntity for the portrait: Epic Fight attaches
        // a ClientAnimator during EntityType.create and its default animation is null
        // for this preview-only entity. That exception used to abort init() before
        // any TerminalButton was created. Use the baked preview texture instead.
        boolean previewResourcePresent = Minecraft.getInstance().getResourceManager()
                .getResource(ALICE_PREVIEW_TEXTURE).isPresent();
        TabletDiagnostics.log("PREVIEW_RENDER_MODE", "static portrait=" + ALICE_PREVIEW_TEXTURE
                + " present=" + previewResourcePresent
                + "; source=" + ALICE_PREVIEW_TEXTURE_WIDTH + "x" + ALICE_PREVIEW_TEXTURE_HEIGHT
                + "; skipped dummy AliceEntity creation to avoid Epic Fight capability initialization");
        rebuildTabletWidgets();
        if (page == SHOP) NetworkHandler.sendToServer(AliceActionPacket.Action.SHOP_BUY, -1);
        lastShopRevision = ClientAliceState.shopRevision;
        TabletDiagnostics.log("SCREEN_INIT_END", diagnosticState(-1, -1));
    }

    private void rebuildTabletWidgets() {
        TabletDiagnostics.log("BUTTON_REBUILD_BEGIN", "page=" + page + " pending=" + pageRebuildPending
                + " shopRevision=" + ClientAliceState.shopRevision + " before=" + terminalButtons.size());
        // This terminal owns its controls completely. Do not register them in
        // Screen.children/renderables: drawing and hit testing are performed
        // directly by this screen using the exact same absolute bounds.
        terminalButtons.clear();
        focusedTerminalButton = -1;
        addTab("⌂  ホーム", HOME);
        addTab("生徒リスト", STUDENT);
        addTab("募集", GACHA);
        addTab("ショップ", SHOP);
        addTab("戦闘・召喚", COMBAT);
        addTerminalButton(leftPos + 365, topPos + 6, 65, 20, Component.literal("青輝石補給"),
                () -> NetworkHandler.sendToServer(AliceActionPacket.Action.DEPOSIT_DIAMONDS), 0xFF2C8DB8, false, ItemStack.EMPTY, "", true);

        switch (page) {
            case HOME -> buildHome();
            case STUDENT -> buildStudent();
            case DETAIL -> buildDetail();
            case GACHA -> buildGacha();
            case SHOP -> buildShop();
            case COMBAT -> buildCombat();
            default -> page = HOME;
        }
        TabletDiagnostics.log("BUTTON_REBUILD_END", diagnosticState(-1, -1));
        if (terminalButtons.isEmpty()) {
            TabletDiagnostics.log("BUTTON_REBUILD_EMPTY", "ERROR: no terminal buttons created for page=" + page);
        }
    }

    private void addTab(String text, int targetPage) {
        int index = targetPage;
        addTerminalButton(leftPos + NAV_X, topPos + NAV_Y + index * 27, NAV_W, NAV_H,
                Component.literal(text), () -> changePage(targetPage), 0xFF277FA8, page == targetPage || (page == DETAIL && targetPage == STUDENT),
                ItemStack.EMPTY, "", true);
    }

    private void buildHome() {
        addTerminalButton(leftPos + 126, topPos + 97, 137, 28, Component.translatable("screen.alicemod.app_student"),
                () -> changePage(STUDENT), 0xFF2489B5, false, new ItemStack(AliceMOD.ALICE_ELEPH.get()), "生徒データ", true);
        addTerminalButton(leftPos + 276, topPos + 97, 137, 28, Component.translatable("screen.alicemod.app_gacha"),
                () -> changePage(GACHA), 0xFF9D75D1, false, new ItemStack(AliceMOD.ALICE_ELEPH.get()), "ピックアップ募集", true);
        addTerminalButton(leftPos + 126, topPos + 133, 137, 28, Component.translatable("screen.alicemod.app_shop"),
                () -> changePage(SHOP), 0xFFB18A47, false, new ItemStack(AliceMOD.TREASURE_CACHE.get()), "本日の入荷", true);
        addTerminalButton(leftPos + 276, topPos + 133, 137, 28, Component.translatable("screen.alicemod.app_battle"),
                () -> changePage(COMBAT), 0xFF318E9D, false, new ItemStack(AliceMOD.TABLET.get()), "戦闘コントロール", true);
    }

    private void buildStudent() {
        addTerminalButton(leftPos + 322, topPos + 135, 94, 23, Component.literal("詳細を開く"),
                () -> changePage(DETAIL), 0xFF288BB6, false, ItemStack.EMPTY, "STATUS", ClientAliceState.ownsAlice);
    }

    private void buildDetail() {
        // The hover cards mirror the exact server-side recipes in AliceData.
        int levelCost = Math.max(1, 1 + ClientAliceState.level / 10);
        addUpgradeAction("screen.alicemod.action_level_up", AliceActionPacket.Action.LEVEL_UP,
                224, 128, 62, 18, 0xFF2788B2,
                List.of(new ItemRequirement(new ItemStack(AliceMOD.REPORT.get()), levelCost)));
        addUpgradeAction("screen.alicemod.action_star_up", AliceActionPacket.Action.UPGRADE_STAR,
                290, 128, 62, 18, 0xFFB18A47,
                List.of(new ItemRequirement(new ItemStack(AliceMOD.ALICE_ELEPH.get()), Math.max(1, ClientAliceState.stars) * 30)));
        addUpgradeAction("screen.alicemod.action_ex_up", AliceActionPacket.Action.UPGRADE_EX,
                356, 128, 62, 18, 0xFF9A6AC8, skillRequirements(ClientAliceState.ex));
        addUpgradeAction("screen.alicemod.action_ns_up", AliceActionPacket.Action.UPGRADE_NS,
                224, 149, 62, 18, 0xFF318CBA, skillRequirements(ClientAliceState.ns));
        addUpgradeAction("screen.alicemod.action_ps_up", AliceActionPacket.Action.UPGRADE_PS,
                290, 149, 62, 18, 0xFF397F9B, skillRequirements(ClientAliceState.ps));
        addUpgradeAction("screen.alicemod.action_ss_up", AliceActionPacket.Action.UPGRADE_SS,
                356, 149, 62, 18, 0xFF537EAA, skillRequirements(ClientAliceState.ss));
    }

    private List<ItemRequirement> skillRequirements(int currentLevel) {
        int level = Math.max(1, currentLevel);
        int next = level + 1;
        List<ItemRequirement> costs = new ArrayList<>();
        costs.add(new ItemRequirement(new ItemStack(AliceMOD.TECH_NOTE.get()), 2 + level));
        costs.add(new ItemRequirement(new ItemStack(AliceMOD.SKILL_DISC.get()), 1 + Math.max(0, (level - 1) / 3)));
        if (next >= 4) costs.add(new ItemRequirement(new ItemStack(AliceMOD.TACTICAL_BD.get()), 1 + (next >= 8 ? 1 : 0)));
        if (next >= 7) costs.add(new ItemRequirement(new ItemStack(AliceMOD.ANCIENT_ARTIFACT.get()), 1));
        return costs;
    }

    private void addUpgradeAction(String key, AliceActionPacket.Action action, int x, int y, int width, int height,
                                  int accent, List<ItemRequirement> requirements) {
        addTerminalButton(leftPos + x, topPos + y, width, height, Component.translatable(key),
                () -> NetworkHandler.sendToServer(action), accent, false, ItemStack.EMPTY, "", ClientAliceState.ownsAlice,
                requirements);
    }

    private void buildGacha() {
        addTerminalButton(leftPos + 126, topPos + 129, 137, 25, Component.translatable("screen.alicemod.gacha_one"),
                () -> NetworkHandler.sendToServer(AliceActionPacket.Action.GACHA_ONE), 0xFF378FC2, false,
                new ItemStack(AliceMOD.ALICE_ELEPH.get()), "1回募集", true);
        addTerminalButton(leftPos + 276, topPos + 129, 137, 25, Component.translatable("screen.alicemod.gacha_ten"),
                () -> NetworkHandler.sendToServer(AliceActionPacket.Action.GACHA_TEN), 0xFF9A72C7, false,
                new ItemStack(AliceMOD.ALICE_ELEPH.get()), "10回募集", true);
    }

    private void buildShop() {
        ItemStack[] stacks = ClientAliceState.shopItems;
        int[] prices = ClientAliceState.shopPrices;
        int[] stocks = ClientAliceState.shopStocks;
        for (int i = 0; i < 10; i++) {
            int col = i % 2;
            int row = i / 2;
            int x = 119 + col * 155;
            int y = 42 + row * 23;
            ItemStack stack = i < stacks.length ? stacks[i] : ItemStack.EMPTY;
            int price = i < prices.length ? prices[i] : 0;
            int stock = i < stocks.length ? stocks[i] : 0;
            int slot = i;
            boolean available = !stack.isEmpty() && stock > 0;
            int quantity = available ? Math.max(1, Math.min(stack.getMaxStackSize(), stock)) : 0;
            int totalPrice = price * quantity;
            String detail = available ? totalPrice + "D  /  " + quantity + "個" : "本日売切・入荷なし";
            addTerminalButton(leftPos + x, topPos + y, 148, 22,
                    available ? stack.getHoverName() : Component.literal("入荷待ち"),
                    () -> NetworkHandler.sendToServer(AliceActionPacket.Action.SHOP_BUY, slot),
                    available ? 0xFFB28A47 : 0xFF465B69, false, stack, detail, available);
        }
    }

    private void buildCombat() {
        int x1 = 252, x2 = 337;
        int y = 46;
        addAction("screen.alicemod.summon", AliceActionPacket.Action.SUMMON, x1, y, 79, 23, 0xFF2696B8);
        addAction("screen.alicemod.store", AliceActionPacket.Action.STORE, x2, y, 79, 23, 0xFF557D9A);
        addAction("screen.alicemod.battle", AliceActionPacket.Action.TOGGLE_BATTLE, x1, y + 27, 79, 23, 0xFF267E9C);
        addAction("screen.alicemod.ex", AliceActionPacket.Action.EX, x2, y + 27, 79, 23, 0xFF9A69C7);
        addAction("screen.alicemod.ranged", AliceActionPacket.Action.RANGED, x1, y + 54, 79, 23, 0xFF398BB5);
        addAction("screen.alicemod.spin", AliceActionPacket.Action.SPIN, x2, y + 54, 79, 23, 0xFFB17D46);
        addAction("screen.alicemod.guard", AliceActionPacket.Action.GUARD, x1, y + 81, 79, 23, 0xFF527FA0);
        addAction("screen.alicemod.fetch_grave", AliceActionPacket.Action.FETCH_GRAVE, x2, y + 81, 79, 23, 0xFF8B6F9F);
    }

    private void addAction(String key, AliceActionPacket.Action action, int x, int y, int width, int height, int accent) {
        addTerminalButton(leftPos + x, topPos + y, width, height, Component.translatable(key),
                () -> NetworkHandler.sendToServer(action), accent, false, ItemStack.EMPTY, "", ClientAliceState.ownsAlice);
    }

    private void addTerminalButton(int x, int y, int width, int height, Component label, Runnable onPress,
                                   int accent, boolean selected, ItemStack icon, String detail, boolean enabled) {
        addTerminalButton(x, y, width, height, label, onPress, accent, selected, icon, detail, enabled, List.of());
    }

    private void addTerminalButton(int x, int y, int width, int height, Component label, Runnable onPress,
                                   int accent, boolean selected, ItemStack icon, String detail, boolean enabled,
                                   List<ItemRequirement> requirements) {
        TerminalButton button = new TerminalButton(x, y, width, height, label, onPress, accent, selected,
                icon == null ? ItemStack.EMPTY : icon.copy(), detail == null ? "" : detail,
                requirements == null ? List.of() : List.copyOf(requirements));
        button.active = enabled;
        terminalButtons.add(button);
        TabletDiagnostics.log("BUTTON_CREATED", "index=" + (terminalButtons.size() - 1) + " " + button.debugDescription());
    }

    private void changePage(int next) {
        if (next == page) { TabletDiagnostics.log("PAGE_CHANGE_IGNORED", "already page=" + page); return; }
        int previous = page;
        page = next;
        TabletDiagnostics.log("PAGE_CHANGE_REQUEST", previous + " -> " + next + " (rebuild next render)");
        // Do not mutate Screen.children during its mouse event dispatch.
        // Rebuild once at the beginning of the next render tick.
        pageRebuildPending = true;
        if (page == SHOP) NetworkHandler.sendToServer(AliceActionPacket.Action.SHOP_BUY, -1);
    }

    @Override protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        if (!diagnosticBgLogged) {
            diagnosticBgLogged = true;
            TabletDiagnostics.log("BACKGROUND_RENDER", "page=" + page + " mouse=" + mouseX + "," + mouseY
                    + " left=" + leftPos + " top=" + topPos + " image=" + imageWidth + "x" + imageHeight
                    + " " + TabletDiagnostics.environment(Minecraft.getInstance(), this));
        }
        int x = leftPos, y = topPos;
        g.fill(x, y, x + imageWidth, y + imageHeight, 0xF3061323);
        g.fill(x + 2, y + 2, x + imageWidth - 2, y + imageHeight - 2, 0xFF0A1C2D);
        g.renderOutline(x, y, imageWidth, imageHeight, 0xFF58BDE2);
        g.fill(x + 3, y + 3, x + imageWidth - 3, y + 30, 0xFF102D45);
        g.fill(x + 9, y + 34, x + 103, y + 170, 0xFF0C253A);
        g.renderOutline(x + 9, y + 34, 94, 136, 0xFF285B78);
        g.fill(x + CONTENT_X, y + CONTENT_Y, x + CONTENT_X + CONTENT_W, y + CONTENT_Y + CONTENT_H, 0xF10E263A);
        g.renderOutline(x + CONTENT_X, y + CONTENT_Y, CONTENT_W, CONTENT_H, 0xFF34718E);
        g.fill(x + 108, y + 174, x + 432, y + 272, 0xFF091A2A);
        g.renderOutline(x + 108, y + 174, 324, 98, 0xFF294F6A);
        g.fill(x + 12, y + 27, x + 430, y + 28, 0xFF397A9A);

        g.drawString(font, "S.C.H.A.L.E.  /  STUDENT MANAGEMENT TERMINAL", x + 12, y + 10, PALE, false);
        g.drawString(font, Component.translatable("screen.alicemod.diamond_count", ClientAliceState.diamonds), x + 258, y + 10, GOLD, false);
        g.drawString(font, pageTitle(), x + CONTENT_X + 10, y + CONTENT_Y + 7, CYAN, false);
        g.drawString(font, "PLAYER INVENTORY  /  素材・報酬", x + 119, y + 177, MUTED, false);

        for (int i = 0; i < 5; i++) {
            if (page == i || (page == DETAIL && i == STUDENT)) {
                int yy = y + NAV_Y + i * 27;
                g.fill(x + NAV_X, yy, x + NAV_X + NAV_W, yy + NAV_H, 0xFF174868);
                g.fill(x + NAV_X, yy, x + NAV_X + 3, yy + NAV_H, CYAN);
                g.renderOutline(x + NAV_X, yy, NAV_W, NAV_H, 0xFF5CC5E7);
            }
        }

        switch (page) {
            case HOME -> drawHome(g);
            case STUDENT -> drawStudent(g, mouseX, mouseY);
            case DETAIL -> drawDetail(g, mouseX, mouseY);
            case GACHA -> drawGacha(g);
            case SHOP -> drawShopHeader(g);
            case COMBAT -> drawCombat(g, mouseX, mouseY);
            default -> { }
        }
    }

    private Component pageTitle() {
        return switch (page) {
            case HOME -> Component.literal("ホーム  /  SYSTEM OVERVIEW");
            case STUDENT -> Component.translatable("screen.alicemod.roster_title");
            case DETAIL -> Component.translatable("screen.alicemod.student_detail_title");
            case GACHA -> Component.translatable("screen.alicemod.gacha_title");
            case SHOP -> Component.translatable("screen.alicemod.shop_title");
            case COMBAT -> Component.translatable("screen.alicemod.combat_title");
            default -> Component.literal("ALICE TERMINAL");
        };
    }

    private void drawHome(GuiGraphics g) {
        int x = leftPos + 124, y = topPos + 50;
        panel(g, x, y, 290, 34, 0xFF12344C, 0xFF2D7797);
        g.drawString(font, "ようこそ、先生。", x + 12, y + 6, PALE, false);
        g.drawString(font, ClientAliceState.ownsAlice ? "天童アリス  /  生徒データ登録済み" : "生徒未登録  /  募集からアリスを迎えましょう",
                x + 12, y + 20, MUTED, false);
        panel(g, x, y + 40, 139, 35, 0xFF132E44, 0xFF286E8D);
        panel(g, x + 151, y + 40, 139, 35, 0xFF2B2243, 0xFF8468B4);
        panel(g, x, y + 80, 139, 35, 0xFF352E20, 0xFF9C7B3E);
        panel(g, x + 151, y + 80, 139, 35, 0xFF12333E, 0xFF327D8E);
        g.drawString(font, "01  生徒管理", x + 12, y + 48, PALE, false);
        g.drawString(font, "育成・ステータス", x + 12, y + 62, MUTED, false);
        g.drawString(font, "02  ピックアップ募集", x + 163, y + 48, PALE, false);
        g.drawString(font, "1回 / 10回", x + 163, y + 62, MUTED, false);
        g.drawString(font, "03  デイリーショップ", x + 12, y + 88, PALE, false);
        g.drawString(font, "アイテムをアイコンで確認", x + 12, y + 102, MUTED, false);
        g.drawString(font, "04  戦術コントロール", x + 163, y + 88, PALE, false);
        g.drawString(font, "召喚・戦闘スキル", x + 163, y + 102, MUTED, false);
    }

    private void drawStudent(GuiGraphics g, int mouseX, int mouseY) {
        int x = leftPos + 120, y = topPos + 42;
        panel(g, x, y, 300, 116, 0xFF102D43, 0xFF3A829E);
        panel(g, x + 8, y + 7, 82, 102, 0xFF0B1E30, 0xFF285C79);
        if (ClientAliceState.ownsAlice) {
            drawAlicePreview(g, x + 7, y + 12, 68, 76);
            g.drawCenteredString(font, "ALICE", x + 49, y + 91, CYAN);
        } else {
            g.drawCenteredString(font, "未募集", x + 49, y + 46, 0xFFFFB8B8);
            g.drawCenteredString(font, "PICK UP", x + 49, y + 62, MUTED);
        }
        g.drawString(font, "MILLENNIUM  /  STRIKER", x + 101, y + 12, CYAN, false);
        g.drawString(font, "天童アリス", x + 101, y + 31, PALE, false);
        if (ClientAliceState.ownsAlice) {
            g.drawString(font, "Lv. " + ClientAliceState.level + " / " + ClientAliceState.maxLevel + "     ★ " + ClientAliceState.stars,
                    x + 101, y + 51, GOLD, false);
            g.drawString(font, "絆レベル  " + ClientAliceState.bond, x + 101, y + 68, MUTED, false);
            g.drawString(font, "HP " + number(ClientAliceState.health) + "   ATK " + number(ClientAliceState.attack)
                    + "   DEF " + number(ClientAliceState.defense), x + 101, y + 89, PALE, false);
            g.drawString(font, "会心 " + number(ClientAliceState.crit) + "   回避 " + number(ClientAliceState.dodge),
                    x + 101, y + 106, MUTED, false);
        } else {
            g.drawString(font, "募集アプリからアリスを獲得してください。", x + 101, y + 58, MUTED, false);
        }
    }

    private void drawDetail(GuiGraphics g, int mouseX, int mouseY) {
        int x = leftPos + 119, y = topPos + 42;
        panel(g, x, y, 94, 119, 0xFF0B1E30, 0xFF337A98);
        if (ClientAliceState.ownsAlice) {
            drawAlicePreview(g, x + 9, y + 8, 76, 82);
        } else {
            g.drawCenteredString(font, "未募集", x + 47, y + 52, 0xFFFFB8B8);
        }
        g.drawCenteredString(font, "★ " + ClientAliceState.stars, x + 47, y + 97, GOLD);
        int tx = leftPos + 224;
        int ty = topPos + 42;
        g.drawString(font, "BASIC STATUS", tx, ty, CYAN, false);
        g.drawString(font, "HP  " + number(ClientAliceState.health) + "   ATK  " + number(ClientAliceState.attack), tx, ty + 14, PALE, false);
        g.drawString(font, "DEF " + number(ClientAliceState.defense) + "   RANGE " + number(ClientAliceState.range), tx, ty + 27, PALE, false);
        g.drawString(font, "CRIT " + number(ClientAliceState.crit) + "   EVA " + number(ClientAliceState.dodge), tx, ty + 40, MUTED, false);
        g.drawString(font, "CRIT DMG " + number(ClientAliceState.critDamage * 100) + "%", tx, ty + 53, MUTED, false);
        g.drawString(font, "SKILL  EX " + ClientAliceState.ex + "/5  NS " + ClientAliceState.ns + "/10", tx, ty + 62, GOLD, false);
        g.drawString(font, "        PS " + ClientAliceState.ps + "/10  SS " + ClientAliceState.ss + "/10", tx, ty + 74, PALE, false);
        if (!ClientAliceState.ownsAlice) g.drawString(font, "未募集：育成機能はロック中", tx, ty + 86, 0xFFFFB8B8, false);
    }

    private void drawGacha(GuiGraphics g) {
        int x = leftPos + 120, y = topPos + 42;
        panel(g, x, y, 300, 81, 0xFF182B4A, 0xFF7664A8);
        g.fill(x + 8, y + 8, x + 13, y + 73, 0xFFB69BE8);
        g.drawString(font, "LIMITED PICK-UP  /  MILLENNIUM", x + 22, y + 10, 0xFFCBB7F5, false);
        g.drawString(font, "天童アリス", x + 22, y + 27, PALE, false);
        g.drawString(font, "提供割合  " + String.format(Locale.ROOT, "%.2f", ClientAliceState.gachaRate * 100.0) + "%",
                x + 22, y + 44, GOLD, false);
        g.drawString(font, "青輝石 12個 / 1回募集　・　120個 / 10回募集", x + 22, y + 57, PALE, false);
        g.drawString(font, "重複時は神名文字10個に変換", x + 22, y + 70, MUTED, false);
        g.renderItem(new ItemStack(AliceMOD.ALICE_ELEPH.get()), x + 260, y + 20);
    }

    private void drawShopHeader(GuiGraphics g) {
        g.drawString(font, "DAILY STOCK  /  ゲーム内1日ごとに更新", leftPos + 120, topPos + 158, MUTED, false);
    }

    /** Renders the pre-baked Alice portrait without constructing an entity. */
    private void drawAlicePreview(GuiGraphics g, int x, int y, int maxWidth, int maxHeight) {
        float scale = Math.min(maxWidth / (float) ALICE_PREVIEW_TEXTURE_WIDTH,
                maxHeight / (float) ALICE_PREVIEW_TEXTURE_HEIGHT);
        int width = Math.max(1, Math.round(ALICE_PREVIEW_TEXTURE_WIDTH * scale));
        int height = Math.max(1, Math.round(ALICE_PREVIEW_TEXTURE_HEIGHT * scale));
        int drawX = x + (maxWidth - width) / 2;
        int drawY = y + (maxHeight - height) / 2;
        // Use the full 665x535 source region and scale it into the target rectangle.
        // The old overload used target width/height as the source region too, sampling
        // only the top-left 76x82 pixels (mostly transparent background).
        g.blit(ALICE_PREVIEW_TEXTURE, drawX, drawY, width, height,
                0.0F, 0.0F,
                ALICE_PREVIEW_TEXTURE_WIDTH, ALICE_PREVIEW_TEXTURE_HEIGHT,
                ALICE_PREVIEW_TEXTURE_WIDTH, ALICE_PREVIEW_TEXTURE_HEIGHT);
    }

    private void drawCombat(GuiGraphics g, int mouseX, int mouseY) {
        int x = leftPos + 119, y = topPos + 42;
        panel(g, x, y, 124, 119, 0xFF0B2033, 0xFF347991);
        if (ClientAliceState.ownsAlice) {
            drawAlicePreview(g, x + 12, y + 8, 100, 84);
        } else {
            g.drawCenteredString(font, "生徒未登録", x + 62, y + 58, 0xFFFFB8B8);
        }
        g.drawCenteredString(font, "TACTICAL UNIT", x + 62, y + 9, CYAN);
        g.drawCenteredString(font, ClientAliceState.ownsAlice ? "ALICE  /  READY" : "NOT RECRUITED",
                x + 62, y + 101, ClientAliceState.ownsAlice ? PALE : 0xFFFFB8B8);
        g.drawString(font, "戦闘コマンド", leftPos + 253, topPos + 34, GOLD, false);
        if (!ClientAliceState.ownsAlice) {
            g.drawString(font, "募集後に召喚・戦闘操作が有効になります。", leftPos + 253, topPos + 156, MUTED, false);
        }
    }

    private void panel(GuiGraphics g, int x, int y, int w, int h, int fill, int outline) {
        g.fill(x, y, x + w, y + h, fill);
        g.renderOutline(x, y, w, h, outline);
    }

    private static String number(double value) { return String.format(Locale.ROOT, "%.1f", value); }

    @Override protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        // All labels are drawn in renderBg to keep their positions independent of vanilla container captions.
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        diagnosticRenderFrames++;
        boolean shopChanged = page == SHOP && lastShopRevision != ClientAliceState.shopRevision;
        if (pageRebuildPending || shopChanged) {
            if (shopChanged) lastShopRevision = ClientAliceState.shopRevision;
            pageRebuildPending = false;
            rebuildTabletWidgets();
        }
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);

        // Draw custom terminal controls explicitly AFTER the container. This is
        // independent of Screen's widget/renderable list and cannot disappear
        // when the container rebuilds its children or slot widgets.
        int customButtonsDrawn = 0;
        for (int i = 0; i < terminalButtons.size(); i++) {
            TerminalButton button = terminalButtons.get(i);
            try {
                button.render(graphics, mouseX, mouseY, i == focusedTerminalButton);
                customButtonsDrawn++;
            } catch (RuntimeException | Error error) {
                TabletDiagnostics.error("BUTTON_RENDER_EXCEPTION", "index=" + i + " " + button.debugDescription(), error);
                throw error;
            }
        }

        if (page == SHOP) {
            for (int i = 0; i < 10 && i < ClientAliceState.shopItems.length; i++) {
                int col = i % 2, row = i / 2;
                int x = leftPos + 119 + col * 155;
                int y = topPos + 42 + row * 23;
                ItemStack stack = ClientAliceState.shopItems[i];
                if (!stack.isEmpty() && mouseX >= x && mouseX <= x + 148 && mouseY >= y && mouseY <= y + 22) {
                    graphics.renderTooltip(font, stack, mouseX, mouseY);
                    break;
                }
            }
        }
        if (page == DETAIL) {
            for (TerminalButton button : terminalButtons) {
                if (button.isMouseOver(mouseX, mouseY) && !button.requirements.isEmpty()) {
                    renderRequirementTooltip(graphics, button.requirements, mouseX, mouseY);
                    break;
                }
            }
        }
        renderTooltip(graphics, mouseX, mouseY);
        int hovered = -1;
        for (int i = terminalButtons.size() - 1; i >= 0; i--) {
            if (terminalButtons.get(i).isMouseOver(mouseX, mouseY)) { hovered = i; break; }
        }
        if (hovered != diagnosticLastHovered) {
            diagnosticLastHovered = hovered;
            TabletDiagnostics.log("HOVER_CHANGE", "hovered=" + hovered + " mouse=" + mouseX + "," + mouseY
                    + " " + (hovered >= 0 ? terminalButtons.get(hovered).debugDescription() : "no custom button"));
        }
        if (diagnosticRenderFrames == 1 || diagnosticLastPage != page
                || diagnosticLastButtonCount != terminalButtons.size() || diagnosticRenderFrames % 180 == 0) {
            diagnosticLastPage = page;
            diagnosticLastButtonCount = terminalButtons.size();
            TabletDiagnostics.log("SCREEN_RENDER_SAMPLE", "frame=" + diagnosticRenderFrames + " partial=" + partialTick
                    + " customButtonsDrawn=" + customButtonsDrawn + "/" + terminalButtons.size()
                    + " " + diagnosticState(mouseX, mouseY));
        }
    }

    @Override public boolean mouseClicked(double mouseX, double mouseY, int mouseButton) {
        TabletDiagnostics.log("SCREEN_MOUSE_CLICK_ENTER", "button=" + mouseButton + " mouse=" + mouseX + "," + mouseY
                + " " + diagnosticState(mouseX, mouseY));
        // Reverse order mirrors normal UI z-order: the last drawn custom control
        // receives the click first. The hitbox is the same rectangle used to draw.
        if (mouseButton == 0) {
            for (int i = terminalButtons.size() - 1; i >= 0; i--) {
                TerminalButton button = terminalButtons.get(i);
                boolean inside = button.isMouseOver(mouseX, mouseY);
                if (inside && !button.active) {
                    TabletDiagnostics.log("BUTTON_HIT_DISABLED", "index=" + i + " " + button.debugDescription());
                    continue;
                }
                if (button.click(mouseX, mouseY)) {
                    focusedTerminalButton = i;
                    TabletDiagnostics.log("BUTTON_HIT", "index=" + i + " " + button.debugDescription());
                    button.press("mouse");
                    TabletDiagnostics.log("SCREEN_MOUSE_CLICK_HANDLED", "customButtonIndex=" + i);
                    return true;
                }
            }
        }
        TabletDiagnostics.log("SCREEN_MOUSE_CLICK_NO_CUSTOM_HIT", "button=" + mouseButton + " mouse=" + mouseX + "," + mouseY
                + " bounds=" + diagnosticButtonBounds());
        boolean handledByContainer = super.mouseClicked(mouseX, mouseY, mouseButton);
        TabletDiagnostics.log("SCREEN_MOUSE_CLICK_SUPER_RESULT", "handled=" + handledByContainer + " page=" + page);
        return handledByContainer;
    }

    @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        TabletDiagnostics.log("SCREEN_KEY_PRESSED", "key=" + keyCode + " scan=" + scanCode + " modifiers=" + modifiers
                + " focused=" + focusedTerminalButton + " page=" + page);
        if (keyCode == 258 && !terminalButtons.isEmpty()) { // Tab
            int direction = (modifiers & 1) != 0 ? -1 : 1; // Shift
            for (int tries = 0; tries < terminalButtons.size(); tries++) {
                focusedTerminalButton = (focusedTerminalButton + direction + terminalButtons.size()) % terminalButtons.size();
                if (terminalButtons.get(focusedTerminalButton).active) return true;
            }
            return true;
        }
        if ((keyCode == 257 || keyCode == 335 || keyCode == 32)
                && focusedTerminalButton >= 0 && focusedTerminalButton < terminalButtons.size()) {
            TerminalButton button = terminalButtons.get(focusedTerminalButton);
            if (button.active) {
                button.press("keyboard");
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    public String diagnosticState(double mouseX, double mouseY) {
        Minecraft mc = Minecraft.getInstance();
        return "page=" + page + " title=" + pageTitle().getString()
                + " left=" + leftPos + " top=" + topPos + " image=" + imageWidth + "x" + imageHeight
                + " screenSize=" + width + "x" + height + " buttons=" + terminalButtons.size()
                + " focused=" + focusedTerminalButton + " pendingRebuild=" + pageRebuildPending
                + " mouse=" + mouseX + "," + mouseY + " " + TabletDiagnostics.environment(mc, this)
                + " bounds=" + diagnosticButtonBounds();
    }

    public String diagnosticButtonBounds() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < terminalButtons.size(); i++) {
            if (i > 0) out.append(" | ");
            out.append('#').append(i).append(' ').append(terminalButtons.get(i).debugDescription());
        }
        return out.toString();
    }

    @Override public void removed() {
        TabletDiagnostics.log("SCREEN_REMOVED", diagnosticState(-1, -1));
        super.removed();
    }

    private void renderRequirementTooltip(GuiGraphics graphics, List<ItemRequirement> requirements, int mouseX, int mouseY) {
        int width = 194;
        int rowHeight = 20;
        int height = 25 + requirements.size() * rowHeight;
        int x = mouseX + 12;
        int y = mouseY + 12;
        if (x + width > this.width - 4) x = mouseX - width - 12;
        if (y + height > this.height - 4) y = mouseY - height - 12;
        x = Math.max(4, x);
        y = Math.max(4, y);

        graphics.fill(x, y, x + width, y + height, 0xF20A1B2B);
        graphics.fill(x + 1, y + 1, x + width - 1, y + 3, 0xFF63DFFF);
        graphics.renderOutline(x, y, width, height, 0xFF4BA9D0);
        graphics.drawString(font, "次の強化に必要な素材", x + 8, y + 8, CYAN, false);

        Player player = Minecraft.getInstance().player;
        for (int i = 0; i < requirements.size(); i++) {
            ItemRequirement requirement = requirements.get(i);
            ItemStack stack = requirement.stack();
            int rowY = y + 22 + i * rowHeight;
            graphics.renderItem(stack, x + 7, rowY);
            graphics.drawString(font, stack.getHoverName(), x + 29, rowY + 2, PALE, false);
            int owned = countInInventory(player, stack);
            String count = "×" + requirement.count() + "  /  所持 " + owned;
            int countX = x + width - 8 - font.width(count);
            graphics.drawString(font, count, countX, rowY + 11, owned >= requirement.count() ? 0xFF8FF0C3 : 0xFFFF9C9C, false);
        }
    }

    private static int countInInventory(Player player, ItemStack template) {
        if (player == null || template.isEmpty()) return 0;
        int total = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (ItemStack.isSameItem(stack, template)) total += stack.getCount();
        }
        return total;
    }

    private record ItemRequirement(ItemStack stack, int count) {
        private ItemRequirement {
            stack = stack.copy();
            count = Math.max(1, count);
        }
    }

    private static final class TerminalButton {
        private final int x;
        private final int y;
        private final int width;
        private final int height;
        private final Component message;
        private final Runnable onPress;
        private final int accent;
        private final boolean selected;
        private final ItemStack icon;
        private final String detail;
        private final List<ItemRequirement> requirements;
        private boolean active;

        private TerminalButton(int x, int y, int width, int height, Component message, Runnable onPress,
                               int accent, boolean selected, ItemStack icon, String detail,
                               List<ItemRequirement> requirements) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.message = message;
            this.onPress = onPress;
            this.accent = accent;
            this.selected = selected;
            this.icon = icon;
            this.detail = detail;
            this.requirements = requirements;
        }

        private boolean isMouseOver(double mouseX, double mouseY) {
            return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
        }

        private boolean click(double mouseX, double mouseY) {
            return active && isMouseOver(mouseX, mouseY);
        }

        private void press(String source) {
            if (!active) {
                TabletDiagnostics.log("BUTTON_PRESS_REJECTED", source + " disabled " + debugDescription());
                return;
            }
            TabletDiagnostics.log("BUTTON_CALLBACK_BEGIN", source + " " + debugDescription());
            try {
                onPress.run();
                TabletDiagnostics.log("BUTTON_CALLBACK_END", source + " " + debugDescription());
            } catch (RuntimeException | Error error) {
                TabletDiagnostics.error("BUTTON_CALLBACK_EXCEPTION", source + " " + debugDescription(), error);
                throw error;
            }
        }

        private String debugDescription() {
            return "label=\"" + message.getString().replace("\"", "\\\"") + "\" bounds=["
                    + x + "," + y + ".." + (x + width) + "," + (y + height) + "] size=" + width + "x" + height
                    + " active=" + active + " selected=" + selected + " icon=" + !icon.isEmpty();
        }

        private void render(GuiGraphics g, int mouseX, int mouseY, boolean focused) {
            boolean hot = isMouseOver(mouseX, mouseY) || focused;
            int background = !active ? 0xFF142332 : selected ? 0xFF174967 : hot ? 0xFF1B4059 : 0xFF102B40;
            g.fill(x, y, x + width, y + height, background);
            g.fill(x, y, x + 3, y + height, active ? accent : 0xFF425767);
            g.renderOutline(x, y, width, height, hot || selected ? 0xFF8CEBFF : 0xFF315F79);
            int textX = x + 8;
            if (!icon.isEmpty()) {
                g.renderItem(icon, x + 6, y + Math.max(2, (height - 16) / 2));
                textX = x + 26;
            }
            int color = !active ? 0xFF718697 : hot ? 0xFFFFFFFF : PALE;
            if (detail.isEmpty()) {
                g.drawCenteredString(Minecraft.getInstance().font, message, x + width / 2, y + (height - 8) / 2, color);
            } else {
                String label = trimToWidth(message.getString(), Math.max(30, x + width - textX - 4));
                g.drawString(Minecraft.getInstance().font, label, textX, y + 4, color, false);
                g.drawString(Minecraft.getInstance().font, detail, textX, y + Math.max(14, height - 10), active ? GOLD : 0xFF718697, false);
            }
            if (hot && active) g.fill(x + width - 7, y + 3, x + width - 4, y + 6, 0xFFB8F4FF);
        }

        private static String trimToWidth(String text, int maxWidth) {
            var font = Minecraft.getInstance().font;
            if (font.width(text) <= maxWidth) return text;
            String value = text;
            while (!value.isEmpty() && font.width(value + "…") > maxWidth) value = value.substring(0, value.length() - 1);
            return value + "…";
        }
    }

}
