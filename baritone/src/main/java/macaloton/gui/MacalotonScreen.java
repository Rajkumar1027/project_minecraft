/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package macaloton.gui;

import macaloton.Macaloton;
import macaloton.MacalotonRuntime;
import macaloton.api.IMacaloton;
import macaloton.api.MacalotonAPI;
import macaloton.config.MacalotonConfig;
import macaloton.config.MacalotonConfigManager;
import macaloton.config.MacalotonConfigValidator;
import macaloton.llm.ProviderHealth;
import macaloton.orders.OrdersDepositStateMachine;
import macaloton.orders.OrdersNavigator;
import macaloton.safety.HookCircuitBreaker;
import macaloton.state.MacalotonStateSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * In-game configuration and live status GUI for Macaloton.
 * Validates all settings before atomic persistence and keeps secrets isolated to {@code secrets.json}.
 */
public class MacalotonScreen extends Screen {

    private enum Tab {
        GENERAL("General & AI"),
        OWNERS("Owners"),
        SECRETS("Secrets"),
        ORDERS("Orders");

        private final String label;

        Tab(String label) {
            this.label = label;
        }
    }

    public record LayoutMetrics(
            int screenWidth,
            int screenHeight,
            int panelLeft,
            int panelTop,
            int panelWidth,
            int panelHeight,
            int panelBottom,
            int titleY,
            int tabY,
            int tabHeight,
            int bodyTop,
            int bodyBottom,
            int statusY,
            int footerY,
            int footerHeight,
            int pageControlsY,
            int ownersPerPage,
            int secretsPerPage,
            int targetsPerPage
    ) {
        public int footerBottom() {
            return footerY + footerHeight;
        }
    }

    public record OrdersLayout(
            int headerLeft,
            int headerTop,
            int headerWidth,
            int headerHeight,
            int cardsTop,
            int cardsBottom,
            int leftCardX,
            int leftCardW,
            int rightCardX,
            int rightCardW
    ) {
        public int headerBottom() {
            return headerTop + headerHeight;
        }

        public int cardsHeight() {
            return Math.max(0, cardsBottom - cardsTop);
        }
    }

    private static final int MAX_PANEL_WIDTH = 460;
    private static final int MIN_PANEL_WIDTH = 280;
    private static final int MAX_PANEL_HEIGHT = 292;
    private static final int MIN_PANEL_HEIGHT = 180;

    private static final int OWNERS_LIST_OFFSET = 34;
    private static final int OWNERS_ROW_STRIDE = 20;
    private static final int SECRETS_LIST_OFFSET = 14;
    private static final int SECRETS_ROW_STRIDE = 23;
    private static final int ORDERS_TARGETS_LIST_OFFSET = 76;
    private static final int ORDERS_TARGETS_ROW_STRIDE = 20;
    private static final int PAGE_BAR_RESERVE = 22;

    private static final int COLOR_PANEL_BG = 0xEE0F172A;
    private static final int COLOR_PANEL_BORDER = 0xFF334155;
    private static final int COLOR_GLASS_PANEL_BG = 0xEA050505;
    private static final int COLOR_GLASS_CARD_BG = 0xCC0B0D14;
    private static final int COLOR_GLASS_CARD_BORDER = 0xFF2A3142;
    private static final int COLOR_GLASS_HEADER_BG = 0xDD10131C;
    private static final int COLOR_ACCENT_ORANGE = 0xFFFF7A18;
    private static final int COLOR_ACCENT_VIOLET = 0xFF8B5CF6;
    private static final int COLOR_TEXT_PRIMARY = 0xFFF8FAFC;
    private static final int COLOR_TEXT_MUTED = 0xFFCBD5E1;
    private static final int COLOR_TEXT_OK = 0xFF4ADE80;
    private static final int COLOR_TEXT_ERR = 0xFFF87171;
    private static final int COLOR_ACCENT = 0xFF38BDF8;

    private final MacalotonRuntime runtime;
    private final MacalotonConfigManager configManager;
    private MacalotonConfig draft;

    private final Map<String, String> pendingSecretChanges = new LinkedHashMap<>();
    private final List<String> secretKeys = new ArrayList<>();

    private Tab activeTab = Tab.GENERAL;
    private int ownersPage = 0;
    private int secretsPage = 0;
    private int targetsPage = 0;

    private String statusMessage = "";
    private boolean statusError = false;

    // Cross-tab preserved text drafts
    private String tokenBudgetText;
    private String ownerInputText = "";
    private String ordersTargetInputText = "";
    private String ordersItemsText;
    private String ordersFullnessText;

    // Active widgets bound for current tab
    private EditBox tokenBudgetBox;
    private EditBox ownerAddBox;
    private EditBox targetAddBox;
    private EditBox ordersItemsBox;
    private EditBox ordersFullnessBox;

    private LayoutMetrics layout;

    public MacalotonScreen(MacalotonRuntime runtime) {
        super(Component.literal("Macaloton Configuration"));
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.configManager = runtime.getConfigManager();
        this.draft = this.configManager.getConfig().copy();
        syncTextDraftsFromConfig();
        refreshSecretKeys();
    }

    public static LayoutMetrics computeLayout(int screenWidth, int screenHeight) {
        int safeW = Math.max(MIN_PANEL_WIDTH, screenWidth);
        int safeH = Math.max(MIN_PANEL_HEIGHT, screenHeight);

        int outerMarginY = safeH <= 260 ? 4 : 8;
        int outerMarginX = safeW <= 320 ? 4 : 8;

        int panelWidth = Math.min(MAX_PANEL_WIDTH, Math.max(MIN_PANEL_WIDTH, safeW - outerMarginX * 2));
        int panelHeight = Math.min(MAX_PANEL_HEIGHT, Math.max(MIN_PANEL_HEIGHT, safeH - outerMarginY * 2));

        int panelLeft = Math.max(outerMarginX, (safeW - panelWidth) / 2);
        int panelTop = Math.max(outerMarginY, (safeH - panelHeight) / 2);
        int panelBottom = Math.min(safeH - outerMarginY, panelTop + panelHeight);
        panelHeight = panelBottom - panelTop;

        int titleY = panelTop + 7;
        int tabY = panelTop + 19;
        int tabHeight = 18;

        int footerHeight = 18;
        int footerY = panelBottom - footerHeight - 5;
        int statusY = footerY - 12;

        int bodyTop = tabY + tabHeight + 5;
        int bodyBottom = statusY - 4;
        int pageControlsY = bodyBottom - 18;

        int ownersAvailable = Math.max(OWNERS_ROW_STRIDE, bodyBottom - PAGE_BAR_RESERVE - (bodyTop + OWNERS_LIST_OFFSET));
        int secretsAvailable = Math.max(SECRETS_ROW_STRIDE, bodyBottom - PAGE_BAR_RESERVE - (bodyTop + SECRETS_LIST_OFFSET));
        int targetsAvailable = Math.max(ORDERS_TARGETS_ROW_STRIDE, bodyBottom - PAGE_BAR_RESERVE - (bodyTop + ORDERS_TARGETS_LIST_OFFSET));

        int ownersPerPage = Math.max(1, ownersAvailable / OWNERS_ROW_STRIDE);
        int secretsPerPage = Math.max(1, secretsAvailable / SECRETS_ROW_STRIDE);
        int targetsPerPage = Math.max(1, targetsAvailable / ORDERS_TARGETS_ROW_STRIDE);

        return new LayoutMetrics(
                safeW,
                safeH,
                panelLeft,
                panelTop,
                panelWidth,
                panelHeight,
                panelBottom,
                titleY,
                tabY,
                tabHeight,
                bodyTop,
                bodyBottom,
                statusY,
                footerY,
                footerHeight,
                pageControlsY,
                ownersPerPage,
                secretsPerPage,
                targetsPerPage
        );
    }

    public static OrdersLayout computeOrdersLayout(LayoutMetrics base) {
        int headerLeft = base.panelLeft() + 10;
        int headerWidth = base.panelWidth() - 20;
        int headerTop = base.bodyTop();
        int headerHeight = 26;
        int cardsTop = headerTop + headerHeight + 4;
        int cardsBottom = Math.max(cardsTop + 96, base.bodyBottom());
        int colGap = 8;
        int leftCardW = (headerWidth - colGap) / 2;
        int rightCardW = headerWidth - colGap - leftCardW;
        int leftCardX = headerLeft;
        int rightCardX = headerLeft + leftCardW + colGap;
        return new OrdersLayout(
                headerLeft,
                headerTop,
                headerWidth,
                headerHeight,
                cardsTop,
                cardsBottom,
                leftCardX,
                leftCardW,
                rightCardX,
                rightCardW
        );
    }

    private void syncTextDraftsFromConfig() {
        this.tokenBudgetText = Integer.toString(this.draft.getTokenBudget());
        this.ordersItemsText = String.join(", ", this.draft.getOrders().getItems());
        this.ordersFullnessText = Double.toString(this.draft.getOrders().getFullnessThreshold());
    }

    private void refreshSecretKeys() {
        this.secretKeys.clear();
        for (String key : this.configManager.getEditableSecretKeys()) {
            String upper = key.toUpperCase(Locale.ROOT);
            // Skip any legacy DB URI keys; database fields are intentionally omitted in this gate.
            if (upper.contains("MONGO") || upper.contains("DATABASE")) {
                continue;
            }
            this.secretKeys.add(key);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        clearWidgets();
        this.tokenBudgetBox = null;
        this.ownerAddBox = null;
        this.targetAddBox = null;
        this.ordersItemsBox = null;
        this.ordersFullnessBox = null;

        this.layout = computeLayout(this.width, this.height);

        // Top tab bar
        int tabCount = Tab.values().length;
        int totalGap = (tabCount - 1) * 4;
        int tabWidth = (this.layout.panelWidth() - 24 - totalGap) / tabCount;
        int tabX = this.layout.panelLeft() + 12;
        for (Tab tab : Tab.values()) {
            String title = tab == this.activeTab ? "[" + tab.label + "]" : tab.label;
            addRenderableWidget(Button.builder(Component.literal(title), b -> switchTab(tab))
                    .bounds(tabX, this.layout.tabY(), tabWidth, this.layout.tabHeight())
                    .build());
            tabX += tabWidth + 4;
        }

        switch (this.activeTab) {
            case GENERAL -> initGeneralTab();
            case OWNERS -> initOwnersTab();
            case SECRETS -> initSecretsTab();
            case ORDERS -> initOrdersTab();
        }

        // Persistent footer buttons anchored strictly inside the visible panel bottom
        int footerY = this.layout.footerY();
        int footerH = this.layout.footerHeight();
        addRenderableWidget(Button.builder(Component.literal("Save"), b -> onSave())
                .bounds(this.layout.panelLeft() + 12, footerY, 88, footerH)
                .build());
        addRenderableWidget(Button.builder(Component.literal("Reload"), b -> onReload())
                .bounds(this.layout.panelLeft() + 106, footerY, 80, footerH)
                .build());
        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
                .bounds(this.layout.panelLeft() + this.layout.panelWidth() - 92, footerY, 80, footerH)
                .build());
    }

    private void switchTab(Tab target) {
        if (this.activeTab == target) {
            return;
        }
        captureCurrentTabInputs();
        this.activeTab = target;
        clearStatus();
        init();
    }

    private void captureCurrentTabInputs() {
        if (this.tokenBudgetBox != null) {
            this.tokenBudgetText = this.tokenBudgetBox.getValue();
        }
        if (this.ownerAddBox != null) {
            this.ownerInputText = this.ownerAddBox.getValue();
        }
        if (this.targetAddBox != null) {
            this.ordersTargetInputText = this.targetAddBox.getValue();
        }
        if (this.ordersItemsBox != null) {
            this.ordersItemsText = this.ordersItemsBox.getValue();
        }
        if (this.ordersFullnessBox != null) {
            this.ordersFullnessText = this.ordersFullnessBox.getValue();
        }
    }

    private void initGeneralTab() {
        int leftX = this.layout.panelLeft() + 14;
        int innerW = this.layout.panelWidth() - 28;
        int btnW = (innerW - 6) / 2;
        int rightX = leftX + btnW + 6;
        int top = this.layout.bodyTop();

        addRenderableWidget(Button.builder(
                Component.literal("Automation: " + onOff(this.draft.isAutomationEnabled())),
                b -> {
                    this.draft.setAutomationEnabled(!this.draft.isAutomationEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(leftX, top, btnW, 18).build());

        addRenderableWidget(Button.builder(
                Component.literal("Whisper Router: " + onOff(this.draft.isWhisperRouterEnabled())),
                b -> {
                    this.draft.setWhisperRouterEnabled(!this.draft.isWhisperRouterEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rightX, top, btnW, 18).build());

        addRenderableWidget(Button.builder(
                Component.literal("Shop: " + onOff(this.draft.getShop().isEnabled())),
                b -> {
                    this.draft.getShop().setEnabled(!this.draft.getShop().isEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(leftX, top + 21, btnW, 18).build());

        addRenderableWidget(Button.builder(
                Component.literal("Orders: " + onOff(this.draft.getOrders().isEnabled())),
                b -> {
                    this.draft.getOrders().setEnabled(!this.draft.getOrders().isEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rightX, top + 21, btnW, 18).build());

        addRenderableWidget(Button.builder(
                Component.literal("HUD Badge: " + onOff(this.draft.isHudEnabled())),
                b -> {
                    this.draft.setHudEnabled(!this.draft.isHudEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(leftX, top + 42, btnW, 18).build());

        addRenderableWidget(Button.builder(
                Component.literal("RL Mode: " + this.draft.getRlMode().getDisplayName()),
                b -> {
                    this.draft.setRlMode(this.draft.getRlMode().next());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rightX, top + 42, btnW, 18).build());

        int budgetInputW = Math.min(140, Math.max(90, innerW - 102));
        this.tokenBudgetBox = new EditBox(this.font, leftX + 94, top + 64, budgetInputW, 18, Component.literal("Token Budget"));
        this.tokenBudgetBox.setMaxLength(16);
        this.tokenBudgetBox.setHint(Component.literal("e.g. 100000"));
        this.tokenBudgetBox.setValue(this.tokenBudgetText == null ? "" : this.tokenBudgetText);
        addRenderableWidget(this.tokenBudgetBox);
    }

    private void initOwnersTab() {
        int leftX = this.layout.panelLeft() + 14;
        int innerW = this.layout.panelWidth() - 28;
        int top = this.layout.bodyTop();
        int addBtnW = 86;
        int boxW = innerW - addBtnW - 6;

        this.ownerAddBox = new EditBox(this.font, leftX, top + 11, boxW, 18, Component.literal("Add Owner Username"));
        this.ownerAddBox.setMaxLength(16);
        this.ownerAddBox.setHint(Component.literal("Username (e.g. SHIFT)"));
        this.ownerAddBox.setValue(this.ownerInputText == null ? "" : this.ownerInputText);
        addRenderableWidget(this.ownerAddBox);

        addRenderableWidget(Button.builder(Component.literal("Add Owner"), b -> addOwnerFromBox())
                .bounds(leftX + boxW + 6, top + 11, addBtnW, 18)
                .build());

        int perPage = this.layout.ownersPerPage();
        List<String> owners = new ArrayList<>(this.draft.getOwnerUsernames());
        int totalPages = Math.max(1, (int) Math.ceil(owners.size() / (double) perPage));
        this.ownersPage = Math.max(0, Math.min(this.ownersPage, totalPages - 1));

        int start = this.ownersPage * perPage;
        int end = Math.min(owners.size(), start + perPage);
        int rowY = top + OWNERS_LIST_OFFSET;
        for (int i = start; i < end; i++) {
            String owner = owners.get(i);
            addRenderableWidget(Button.builder(Component.literal("Remove"), b -> {
                captureCurrentTabInputs();
                List<String> next = new ArrayList<>(this.draft.getOwnerUsernames());
                next.remove(owner);
                this.draft.setOwnerUsernames(next);
                clearStatus();
                init();
            }).bounds(this.layout.panelLeft() + this.layout.panelWidth() - 82, rowY, 68, 17).build());
            rowY += OWNERS_ROW_STRIDE;
        }

        addPageControls(this.layout.pageControlsY(), this.ownersPage, totalPages, p -> {
            captureCurrentTabInputs();
            this.ownersPage = p;
            init();
        });
    }

    private void addOwnerFromBox() {
        String candidate = this.ownerAddBox == null ? "" : this.ownerAddBox.getValue().trim();
        this.ownerInputText = candidate;
        if (!MacalotonConfigValidator.isValidMinecraftUsername(candidate)) {
            setStatus("Invalid owner username (expected 1-16 chars A-Z, 0-9, _)", true);
            return;
        }
        List<String> next = new ArrayList<>(this.draft.getOwnerUsernames());
        for (String existing : next) {
            if (existing.equalsIgnoreCase(candidate)) {
                setStatus("Owner '" + candidate + "' is already in the allowlist", true);
                return;
            }
        }
        next.add(candidate);
        this.draft.setOwnerUsernames(next);
        this.ownerInputText = "";
        setStatus("Added owner '" + candidate + "' to draft (click Save to persist)", false);
        init();
    }

    private void initSecretsTab() {
        int perPage = this.layout.secretsPerPage();
        int totalPages = Math.max(1, (int) Math.ceil(this.secretKeys.size() / (double) perPage));
        this.secretsPage = Math.max(0, Math.min(this.secretsPage, totalPages - 1));

        int labelColW = 138;
        int clearBtnW = 56;
        int inputX = this.layout.panelLeft() + 14 + labelColW;
        int clearX = this.layout.panelLeft() + this.layout.panelWidth() - 14 - clearBtnW;
        int inputW = Math.max(70, clearX - inputX - 6);

        int start = this.secretsPage * perPage;
        int end = Math.min(this.secretKeys.size(), start + perPage);
        int rowY = this.layout.bodyTop() + SECRETS_LIST_OFFSET;
        for (int i = start; i < end; i++) {
            String key = this.secretKeys.get(i);
            MaskedEditBox secretBox = new MaskedEditBox(
                    this.font,
                    inputX,
                    rowY,
                    inputW,
                    18,
                    Component.literal("Secret Value")
            );
            secretBox.setMaxLength(256);
            secretBox.setHint(Component.literal("Paste key (blank keeps saved)"));
            String pending = this.pendingSecretChanges.get(key);
            if (pending != null) {
                secretBox.setValue(pending);
            }
            secretBox.setResponder(val -> this.pendingSecretChanges.put(key, val));
            addRenderableWidget(secretBox);

            addRenderableWidget(Button.builder(Component.literal("Clear"), b -> {
                this.pendingSecretChanges.put(key, "");
                setStatus("Queued clear for " + key + " (click Save to write secrets.json)", false);
                init();
            }).bounds(clearX, rowY, clearBtnW, 18).build());

            rowY += SECRETS_ROW_STRIDE;
        }

        addPageControls(this.layout.pageControlsY(), this.secretsPage, totalPages, p -> {
            this.secretsPage = p;
            init();
        });
    }

    private void initOrdersTab() {
        OrdersLayout ol = computeOrdersLayout(this.layout);
        int headerY = ol.headerTop() + 4;
        int dryRunW = 54;
        int runNowW = 56;
        int dryRunX = ol.headerLeft() + ol.headerWidth() - 6 - dryRunW;
        int runNowX = dryRunX - 4 - runNowW;

        addRenderableWidget(Button.builder(Component.literal("Run Now"), b -> runOrdersFromGui(false))
                .bounds(runNowX, headerY, runNowW, 18)
                .build());
        addRenderableWidget(Button.builder(Component.literal("Dry Run"), b -> runOrdersFromGui(true))
                .bounds(dryRunX, headerY, dryRunW, 18)
                .build());

        // Left Card: Order Rule & Buyer
        int lx = ol.leftCardX() + 6;
        int lw = ol.leftCardW() - 12;
        int lt = ol.cardsTop() + 14;

        int addBtnW = 34;
        int buyerBoxW = Math.max(60, lw - addBtnW - 4);
        this.targetAddBox = new EditBox(this.font, lx, lt, buyerBoxW, 16, Component.literal("Target Buyer"));
        this.targetAddBox.setMaxLength(32);
        this.targetAddBox.setHint(Component.literal("Buyer (blank = /orders)"));
        this.targetAddBox.setValue(this.ordersTargetInputText == null ? "" : this.ordersTargetInputText);
        addRenderableWidget(this.targetAddBox);

        addRenderableWidget(Button.builder(Component.literal("Add"), b -> addOrderTargetFromBox())
                .bounds(lx + buyerBoxW + 4, lt, addBtnW, 16)
                .build());

        // Row 2: Active buyer chips (click to remove) + owner quick-add chips
        int chipY = lt + 19;
        int chipX = lx;
        int chipMaxX = lx + lw;
        List<String> targets = new ArrayList<>(this.draft.getOrders().getTargetPlayers());
        for (String target : targets) {
            String chipLabel = target + " x";
            int cw = Math.min(lw, this.font.width(chipLabel) + 10);
            if (chipX + cw > chipMaxX) {
                break;
            }
            addRenderableWidget(Button.builder(Component.literal(chipLabel), b -> {
                captureCurrentTabInputs();
                List<String> next = new ArrayList<>(this.draft.getOrders().getTargetPlayers());
                next.remove(target);
                this.draft.getOrders().setTargetPlayers(next);
                clearStatus();
                init();
            }).bounds(chipX, chipY, cw, 15).build());
            chipX += cw + 3;
        }
        for (String owner : this.draft.getOwnerUsernames()) {
            if (isInTargetPlayersIgnoreCase(owner)) {
                continue;
            }
            String chipLabel = "+ " + owner;
            int cw = Math.min(80, this.font.width(chipLabel) + 10);
            if (chipX + cw > chipMaxX) {
                break;
            }
            addRenderableWidget(Button.builder(Component.literal(chipLabel), b -> addOrderTarget(owner))
                    .bounds(chipX, chipY, cw, 15)
                    .build());
            chipX += cw + 3;
        }

        // Row 3: Item ID box + 16x16 live item preview slot on the right
        int itemRowY = lt + 37;
        int itemBoxW = Math.max(70, lw - 22);
        this.ordersItemsBox = new EditBox(this.font, lx, itemRowY, itemBoxW, 16, Component.literal("Orders Items"));
        this.ordersItemsBox.setMaxLength(512);
        this.ordersItemsBox.setHint(Component.literal("minecraft:iron_ingot, ..."));
        this.ordersItemsBox.setValue(this.ordersItemsText == null ? "" : this.ordersItemsText);
        addRenderableWidget(this.ordersItemsBox);

        // Row 4: Item quick preset chips + Held
        int presetY = lt + 56;
        int presetGap = 3;
        int presetW = (lw - presetGap * 3) / 4;
        addRenderableWidget(Button.builder(Component.literal("Iron"), b -> applyPresetItem("minecraft:iron_ingot"))
                .bounds(lx, presetY, presetW, 15).build());
        addRenderableWidget(Button.builder(Component.literal("Bone"), b -> applyPresetItem("minecraft:bone"))
                .bounds(lx + (presetW + presetGap), presetY, presetW, 15).build());
        addRenderableWidget(Button.builder(Component.literal("Sculk"), b -> applyPresetItem("minecraft:sculk"))
                .bounds(lx + (presetW + presetGap) * 2, presetY, presetW, 15).build());
        addRenderableWidget(Button.builder(Component.literal("Held"), b -> addHeldItemToOrders())
                .bounds(lx + (presetW + presetGap) * 3, presetY, lw - (presetW + presetGap) * 3, 15).build());

        // Row 5: Browse All Items... + Clear
        int browseY = lt + 74;
        int clearW = 44;
        int browseW = lw - clearW - 4;
        addRenderableWidget(Button.builder(Component.literal("Browse All Items..."), b -> openItemPicker())
                .bounds(lx, browseY, browseW, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Clear"), b -> {
            captureCurrentTabInputs();
            this.ordersItemsText = "";
            if (this.ordersItemsBox != null) {
                this.ordersItemsBox.setValue("");
            }
            setStatus("Cleared Orders items list", false);
        }).bounds(lx + browseW + 4, browseY, clearW, 16).build());

        // Right Card: Automation & Timing
        int rx = ol.rightCardX() + 6;
        int rw = ol.rightCardW() - 12;
        int rt = ol.cardsTop() + 14;

        // Row 1: Automation + Orders master toggles
        int halfW = (rw - 4) / 2;
        addRenderableWidget(Button.builder(
                Component.literal("Auto: " + onOff(this.draft.isAutomationEnabled())),
                b -> {
                    this.draft.setAutomationEnabled(!this.draft.isAutomationEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rx, rt, halfW, 16).build());
        addRenderableWidget(Button.builder(
                Component.literal("Orders: " + onOff(this.draft.getOrders().isEnabled())),
                b -> {
                    this.draft.getOrders().setEnabled(!this.draft.getOrders().isEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rx + halfW + 4, rt, rw - halfW - 4, 16).build());

        // Row 2: Auto-Trigger, Sound, Chat
        int thirdGap = 3;
        int thirdW = (rw - thirdGap * 2) / 3;
        addRenderableWidget(Button.builder(
                Component.literal("Trig:" + onOff(this.draft.getOrders().isAutoTrigger())),
                b -> {
                    this.draft.getOrders().setAutoTrigger(!this.draft.getOrders().isAutoTrigger());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rx, rt + 19, thirdW, 16).build());
        addRenderableWidget(Button.builder(
                Component.literal("Snd:" + onOff(this.draft.getOrders().isSoundEnabled())),
                b -> {
                    this.draft.getOrders().setSoundEnabled(!this.draft.getOrders().isSoundEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rx + thirdW + thirdGap, rt + 19, thirdW, 16).build());
        addRenderableWidget(Button.builder(
                Component.literal("Chat:" + onOff(this.draft.getOrders().isChatMessagesEnabled())),
                b -> {
                    this.draft.getOrders().setChatMessagesEnabled(!this.draft.getOrders().isChatMessagesEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rx + (thirdW + thirdGap) * 2, rt + 19, rw - (thirdW + thirdGap) * 2, 16).build());

        // Row 3: Fullness presets (75%, 85%, 95%, Full)
        int fullY = rt + 38;
        double[] fullnessPresets = {0.75, 0.85, 0.95, 1.0};
        String[] fullnessLabels = {"75%", "85%", "95%", "Full"};
        int quadGap = 3;
        int quadW = (rw - quadGap * 3) / 4;
        for (int i = 0; i < fullnessPresets.length; i++) {
            double val = fullnessPresets[i];
            boolean selected = Math.abs(this.draft.getOrders().getFullnessThreshold() - val) < 0.015;
            String lbl = selected ? "[" + fullnessLabels[i] + "]" : fullnessLabels[i];
            int bx = rx + (quadW + quadGap) * i;
            int bw = (i == fullnessPresets.length - 1) ? (rw - (quadW + quadGap) * 3) : quadW;
            addRenderableWidget(Button.builder(Component.literal(lbl), b -> {
                captureCurrentTabInputs();
                this.draft.getOrders().setFullnessThreshold(val);
                this.ordersFullnessText = Double.toString(val);
                init();
            }).bounds(bx, fullY, bw, 15).build());
        }

        // Row 4: Transfer speed presets (0t, 1t, 2t, 5t)
        int speedY = rt + 56;
        int[] speedPresets = {0, 1, 2, 5};
        for (int i = 0; i < speedPresets.length; i++) {
            int ticks = speedPresets[i];
            boolean selected = this.draft.getOrders().getClickDelayTicks() == ticks;
            String lbl = selected ? "[" + ticks + "t]" : (ticks + "t");
            int bx = rx + (quadW + quadGap) * i;
            int bw = (i == speedPresets.length - 1) ? (rw - (quadW + quadGap) * 3) : quadW;
            addRenderableWidget(Button.builder(Component.literal(lbl), b -> {
                captureCurrentTabInputs();
                this.draft.getOrders().setClickDelayTicks(ticks);
                init();
            }).bounds(bx, speedY, bw, 15).build());
        }

        // Row 5: Cooldown presets (10s, 15s, 30s, 60s)
        int cdY = rt + 74;
        int[] cdPresets = {10, 15, 30, 60};
        for (int i = 0; i < cdPresets.length; i++) {
            int secs = cdPresets[i];
            boolean selected = this.draft.getOrders().getCooldownSeconds() == secs;
            String lbl = selected ? "[" + secs + "s]" : (secs + "s");
            int bx = rx + (quadW + quadGap) * i;
            int bw = (i == cdPresets.length - 1) ? (rw - (quadW + quadGap) * 3) : quadW;
            addRenderableWidget(Button.builder(Component.literal(lbl), b -> {
                captureCurrentTabInputs();
                this.draft.getOrders().setCooldownSeconds(secs);
                init();
            }).bounds(bx, cdY, bw, 15).build());
        }
    }

    private void applyPresetItem(String registryId) {
        captureCurrentTabInputs();
        onOrderItemPicked(registryId);
        init();
    }

    private void runOrdersFromGui(boolean dryRun) {
        if (!commitAndSaveDraft()) {
            return;
        }
        IMacaloton primary = MacalotonAPI.getProvider().getPrimaryMacaloton();
        if (!(primary instanceof Macaloton impl)) {
            setStatus("Primary Macaloton instance unavailable", true);
            return;
        }
        String err = this.runtime.getOrdersNavigator().requestDeposit(Minecraft.getInstance(), impl, this.runtime, dryRun);
        if (err != null) {
            setStatus(err, true);
        } else {
            setStatus(dryRun ? "Started /orders dry-run cycle" : "Started /orders deposit cycle", false);
            onClose();
        }
    }

    private boolean isInTargetPlayersIgnoreCase(String candidate) {
        for (String existing : this.draft.getOrders().getTargetPlayers()) {
            if (existing != null && existing.equalsIgnoreCase(candidate)) {
                return true;
            }
        }
        return false;
    }

    private void openItemPicker() {
        captureCurrentTabInputs();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gui != null) {
            mc.gui.setScreen(new MacalotonItemPickerScreen(this, this::onOrderItemPicked));
        }
    }

    private void addHeldItemToOrders() {
        captureCurrentTabInputs();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            setStatus("Held item unavailable (not in-world)", true);
            return;
        }
        ItemStack held = mc.player.getMainHandItem();
        if (held == null || held.isEmpty() || held.getItem() == Items.AIR) {
            setStatus("Main hand is empty; hold an item first", true);
            return;
        }
        Identifier key = BuiltInRegistries.ITEM.getKey(held.getItem());
        if (key == null || "minecraft:air".equals(key.toString())) {
            setStatus("Main hand item has no registry ID", true);
            return;
        }
        onOrderItemPicked(key.toString());
        init();
    }

    private void onOrderItemPicked(String registryId) {
        try {
            String updated = MacalotonConfigValidator.appendUniqueItemId(this.ordersItemsText, registryId);
            boolean unchanged = updated.equals(this.ordersItemsText);
            this.ordersItemsText = updated;
            if (this.ordersItemsBox != null) {
                this.ordersItemsBox.setValue(updated);
            }
            setStatus(unchanged
                    ? "Item '" + registryId + "' is already in Orders items"
                    : "Added '" + registryId + "' to Orders items (click Save to persist)", false);
        } catch (IllegalArgumentException ex) {
            setStatus(ex.getMessage(), true);
        }
    }

    private void addOrderTargetFromBox() {
        captureCurrentTabInputs();
        addOrderTarget(this.ordersTargetInputText);
    }

    private void addOrderTarget(String rawCandidate) {
        String candidate = MacalotonConfigValidator.normalizeOrdersTargetBuyer(rawCandidate);
        try {
            List<String> next = new ArrayList<>(this.draft.getOrders().getTargetPlayers());
            next.add(candidate);
            List<String> validated = MacalotonConfigValidator.validateOrdersTargetPlayers(next);
            this.draft.getOrders().setTargetPlayers(validated);
            String rawTrimmed = this.ordersTargetInputText == null ? "" : this.ordersTargetInputText.trim();
            if (candidate.equals(MacalotonConfigValidator.normalizeOrdersTargetBuyer(rawTrimmed))) {
                this.ordersTargetInputText = "";
            }
            setStatus("Added orders target '" + candidate + "' to draft", false);
            init();
        } catch (IllegalArgumentException ex) {
            setStatus(ex.getMessage(), true);
        }
    }

    private void addPageControls(int y, int currentPage, int totalPages, java.util.function.IntConsumer onPage) {
        if (totalPages <= 1) {
            return;
        }
        Button prev = Button.builder(Component.literal("< Prev"), b -> {
            if (currentPage > 0) {
                onPage.accept(currentPage - 1);
            }
        }).bounds(this.layout.panelLeft() + 14, y, 60, 17).build();
        prev.active = currentPage > 0;
        addRenderableWidget(prev);

        Button next = Button.builder(Component.literal("Next >"), b -> {
            if (currentPage + 1 < totalPages) {
                onPage.accept(currentPage + 1);
            }
        }).bounds(this.layout.panelLeft() + 78, y, 60, 17).build();
        next.active = currentPage + 1 < totalPages;
        addRenderableWidget(next);
    }

    private void onSave() {
        commitAndSaveDraft();
    }

    private boolean commitAndSaveDraft() {
        final boolean[] ok = {false};
        HookCircuitBreaker.global().runGuarded("MacalotonScreen.save", () -> {
            captureCurrentTabInputs();
            try {
                int parsedBudget = MacalotonConfigValidator.parseTokenBudget(this.tokenBudgetText);
                double parsedFullness = MacalotonConfigValidator.parseFullnessThreshold(this.ordersFullnessText);
                List<String> parsedItems = MacalotonConfigValidator.normalizeAndValidateItemIds(
                        MacalotonConfigValidator.parseCommaSeparatedTokens(this.ordersItemsText)
                );

                MacalotonConfig candidate = this.draft.copy();
                candidate.setTokenBudget(parsedBudget);
                candidate.getOrders().setFullnessThreshold(parsedFullness);
                candidate.getOrders().setItems(parsedItems);

                boolean committedPendingTarget = false;
                String normalizedPendingTarget = MacalotonConfigValidator.normalizeOrdersTargetBuyer(this.ordersTargetInputText);
                if (!normalizedPendingTarget.isBlank()) {
                    List<String> targets = new ArrayList<>(candidate.getOrders().getTargetPlayers());
                    targets.add(normalizedPendingTarget);
                    candidate.getOrders().setTargetPlayers(
                            MacalotonConfigValidator.validateOrdersTargetPlayers(targets)
                    );
                    committedPendingTarget = true;
                }

                MacalotonConfigValidator.ValidationResult validation = MacalotonConfigValidator.validateForSave(candidate);
                if (!validation.valid()) {
                    setStatus(validation.errorMessage(), true);
                    return;
                }

                this.configManager.saveConfig(validation.normalized());
                boolean savedSecrets = !this.pendingSecretChanges.isEmpty();
                if (savedSecrets) {
                    this.configManager.saveSecrets(this.pendingSecretChanges);
                    this.pendingSecretChanges.clear();
                    this.runtime.getLlmRouter().resetHealthForReload();
                }

                if (committedPendingTarget) {
                    this.ordersTargetInputText = "";
                }
                this.draft = this.configManager.getConfig().copy();
                syncTextDraftsFromConfig();
                refreshSecretKeys();
                setStatus(savedSecrets ? "Saved config.json and secrets.json" : "Saved config.json", false);
                init();
                ok[0] = true;
            } catch (IllegalArgumentException ex) {
                setStatus(ex.getMessage(), true);
            } catch (Exception ex) {
                setStatus("Save failed: " + ex.getClass().getSimpleName(), true);
            }
        });
        return ok[0];
    }

    private void onReload() {
        HookCircuitBreaker.global().runGuarded("MacalotonScreen.reload", () -> {
            this.runtime.reloadConfig();
            this.draft = this.configManager.getConfig().copy();
            this.pendingSecretChanges.clear();
            syncTextDraftsFromConfig();
            refreshSecretKeys();
            setStatus("Reloaded configuration from disk", false);
            init();
        });
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        super.extractBackground(graphics, mouseX, mouseY, partialTicks);
        if (this.layout == null) {
            this.layout = computeLayout(this.width, this.height);
        }
        if (this.activeTab == Tab.ORDERS) {
            graphics.fill(
                    this.layout.panelLeft(),
                    this.layout.panelTop(),
                    this.layout.panelLeft() + this.layout.panelWidth(),
                    this.layout.panelBottom(),
                    COLOR_GLASS_PANEL_BG
            );
            graphics.outline(
                    this.layout.panelLeft(),
                    this.layout.panelTop(),
                    this.layout.panelWidth(),
                    this.layout.panelHeight(),
                    COLOR_GLASS_CARD_BORDER
            );
            OrdersLayout ol = computeOrdersLayout(this.layout);
            graphics.fill(ol.headerLeft(), ol.headerTop(), ol.headerLeft() + ol.headerWidth(), ol.headerBottom(), COLOR_GLASS_HEADER_BG);
            graphics.outline(ol.headerLeft(), ol.headerTop(), ol.headerWidth(), ol.headerHeight(), COLOR_GLASS_CARD_BORDER);

            graphics.fill(ol.leftCardX(), ol.cardsTop(), ol.leftCardX() + ol.leftCardW(), ol.cardsBottom(), COLOR_GLASS_CARD_BG);
            graphics.outline(ol.leftCardX(), ol.cardsTop(), ol.leftCardW(), ol.cardsHeight(), COLOR_GLASS_CARD_BORDER);
            graphics.fill(ol.leftCardX(), ol.cardsTop(), ol.leftCardX() + ol.leftCardW(), ol.cardsTop() + 2, COLOR_ACCENT_ORANGE);

            graphics.fill(ol.rightCardX(), ol.cardsTop(), ol.rightCardX() + ol.rightCardW(), ol.cardsBottom(), COLOR_GLASS_CARD_BG);
            graphics.outline(ol.rightCardX(), ol.cardsTop(), ol.rightCardW(), ol.cardsHeight(), COLOR_GLASS_CARD_BORDER);
            graphics.fill(ol.rightCardX(), ol.cardsTop(), ol.rightCardX() + ol.rightCardW(), ol.cardsTop() + 2, COLOR_ACCENT_VIOLET);
            return;
        }
        graphics.fill(
                this.layout.panelLeft(),
                this.layout.panelTop(),
                this.layout.panelLeft() + this.layout.panelWidth(),
                this.layout.panelBottom(),
                COLOR_PANEL_BG
        );
        graphics.outline(
                this.layout.panelLeft(),
                this.layout.panelTop(),
                this.layout.panelWidth(),
                this.layout.panelHeight(),
                COLOR_PANEL_BORDER
        );
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTicks);
        if (this.layout == null) {
            this.layout = computeLayout(this.width, this.height);
        }

        Font font = this.font;
        graphics.text(font, "Macaloton Configuration", this.layout.panelLeft() + 14, this.layout.titleY(), COLOR_ACCENT);
        String verText = this.runtime.getBuildInfo().version();
        graphics.text(font, verText, this.layout.panelLeft() + this.layout.panelWidth() - font.width(verText) - 14, this.layout.titleY(), COLOR_TEXT_MUTED);

        switch (this.activeTab) {
            case GENERAL -> renderGeneralLabels(graphics);
            case OWNERS -> renderOwnersLabels(graphics);
            case SECRETS -> renderSecretsLabels(graphics);
            case ORDERS -> renderOrdersLabels(graphics);
        }

        if (!this.statusMessage.isEmpty()) {
            int color = this.statusError ? COLOR_TEXT_ERR : COLOR_TEXT_OK;
            String clipped = this.font.plainSubstrByWidth(this.statusMessage, this.layout.panelWidth() - 28);
            graphics.text(font, clipped, this.layout.panelLeft() + 14, this.layout.statusY(), color);
        }
    }

    private void renderGeneralLabels(GuiGraphicsExtractor graphics) {
        int leftX = this.layout.panelLeft() + 14;
        int top = this.layout.bodyTop();
        graphics.text(this.font, "Token Budget:", leftX, top + 68, COLOR_TEXT_PRIMARY);

        int statsY = top + 88;
        MacalotonBotState state = this.runtime.resolveBotState();
        graphics.text(this.font, "Bot State: " + state.name(), leftX, statsY, state.getArgbAccent());
        if (statsY + 12 < this.layout.bodyBottom()) {
            graphics.text(this.font,
                    "Tokens Used: " + this.runtime.getTotalTokensUsed() + " / " + this.draft.getTokenBudget(),
                    leftX, statsY + 12, COLOR_TEXT_PRIMARY);
        }
        if (statsY + 24 < this.layout.bodyBottom()) {
            graphics.text(this.font,
                    this.font.plainSubstrByWidth(
                            "Shop Spend: " + this.runtime.getShopSpendTotal()
                                    + " | Eff: Shop=" + onOff(this.draft.isShopEffective())
                                    + " Orders=" + onOff(this.draft.isOrdersEffective()),
                            this.layout.panelWidth() - 28),
                    leftX, statsY + 24, COLOR_TEXT_MUTED);
        }
        if (statsY + 36 < this.layout.bodyBottom()) {
            graphics.text(this.font, summarizeProviderStatus(), leftX, statsY + 36, COLOR_TEXT_MUTED);
        }
    }

    private String summarizeProviderStatus() {
        List<ProviderHealth.Snapshot> snapshots = this.runtime.getLlmRouter().getHealthSnapshots();
        long totalFailovers = this.runtime.getLlmRouter().getTotalFailovers();
        String activeName = this.runtime.getLlmRouter().getActiveProviderName();
        ProviderHealth.Snapshot primary = null;
        for (ProviderHealth.Snapshot s : snapshots) {
            if (s.active()) {
                primary = s;
                break;
            }
            if (primary == null) {
                primary = s;
            }
        }
        String label = primary != null
                ? primary.name() + " (HTTP " + (primary.lastHttpStatus() == 0 ? "-" : primary.lastHttpStatus()) + ")"
                : (activeName != null ? activeName : "none");
        return this.font.plainSubstrByWidth("Provider: " + label + " | Failovers: " + totalFailovers, this.layout.panelWidth() - 28);
    }

    private void renderOwnersLabels(GuiGraphicsExtractor graphics) {
        int leftX = this.layout.panelLeft() + 14;
        int top = this.layout.bodyTop();
        graphics.text(this.font, "Owner Username (allowlisted commands & whispers):", leftX, top, COLOR_TEXT_PRIMARY);

        List<String> owners = this.draft.getOwnerUsernames();
        if (owners.isEmpty()) {
            graphics.text(this.font, "No allowlisted owners configured.", leftX, top + OWNERS_LIST_OFFSET + 4, COLOR_TEXT_MUTED);
            return;
        }
        int perPage = this.layout.ownersPerPage();
        int start = this.ownersPage * perPage;
        int end = Math.min(owners.size(), start + perPage);
        int rowY = top + OWNERS_LIST_OFFSET + 4;
        for (int i = start; i < end; i++) {
            graphics.text(this.font, "- " + owners.get(i), leftX + 2, rowY, COLOR_TEXT_PRIMARY);
            rowY += OWNERS_ROW_STRIDE;
        }
        renderPageIndicator(graphics, this.layout.pageControlsY() + 4, this.ownersPage, owners.size(), perPage);
    }

    private void renderSecretsLabels(GuiGraphicsExtractor graphics) {
        int leftX = this.layout.panelLeft() + 14;
        int top = this.layout.bodyTop();
        graphics.text(this.font,
                this.font.plainSubstrByWidth("API keys write ONLY to secrets.json (never logged or saved to config.json).",
                        this.layout.panelWidth() - 28),
                leftX, top, COLOR_TEXT_MUTED);

        if (this.secretKeys.isEmpty()) {
            graphics.text(this.font, "No secret keys defined by configured providers.", leftX, top + SECRETS_LIST_OFFSET + 4, COLOR_TEXT_MUTED);
            return;
        }

        int perPage = this.layout.secretsPerPage();
        int start = this.secretsPage * perPage;
        int end = Math.min(this.secretKeys.size(), start + perPage);
        int rowY = top + SECRETS_LIST_OFFSET + 5;
        for (int i = start; i < end; i++) {
            String key = this.secretKeys.get(i);
            String badge = secretStateBadge(key);
            String label = this.font.plainSubstrByWidth(key + " " + badge, 132);
            graphics.text(this.font, label, leftX, rowY, COLOR_TEXT_PRIMARY);
            rowY += SECRETS_ROW_STRIDE;
        }
        renderPageIndicator(graphics, this.layout.pageControlsY() + 4, this.secretsPage, this.secretKeys.size(), perPage);
    }

    private String secretStateBadge(String key) {
        if (this.pendingSecretChanges.containsKey(key)) {
            return this.pendingSecretChanges.get(key).isBlank() ? "[clear]" : "[edit]";
        }
        if (this.configManager.hasStoredFileSecret(key)) {
            return "[saved]";
        }
        return this.configManager.resolveSecret(key) != null ? "[env]" : "[unset]";
    }

    private void renderOrdersLabels(GuiGraphicsExtractor graphics) {
        OrdersLayout ol = computeOrdersLayout(this.layout);
        OrdersNavigator nav = this.runtime.getOrdersNavigator();
        MacalotonStateSnapshot snap = this.runtime.captureStateSnapshot();
        MacalotonStateSnapshot.InventorySummary inv = snap.inventory();
        int occupied = inv != null ? inv.occupiedSlots() : 0;
        int total = inv != null && inv.totalSlots() > 0 ? inv.totalSlots() : 36;
        double ratio = OrdersDepositStateMachine.computeFillRatio(inv);
        int pct = (int) Math.round(ratio * 100.0);

        // Header status badge + inventory fullness bar
        String badge;
        int badgeColor;
        if (nav != null && nav.isActive()) {
            badge = "RUNNING";
            badgeColor = COLOR_ACCENT_ORANGE;
        } else if (this.draft.isOrdersEffective()) {
            badge = "ARMED";
            badgeColor = COLOR_TEXT_OK;
        } else {
            badge = "DISARMED";
            badgeColor = COLOR_TEXT_ERR;
        }
        int hx = ol.headerLeft() + 6;
        int hy = ol.headerTop() + 9;
        graphics.text(this.font, badge, hx, hy, badgeColor);

        int barX = hx + this.font.width(badge) + 8;
        int barMaxX = ol.headerLeft() + ol.headerWidth() - 126;
        String invText = occupied + "/" + total + " (" + pct + "%)";
        int textW = this.font.width(invText);
        if (barX + textW + 24 < barMaxX) {
            int barW = Math.min(80, barMaxX - barX - textW - 8);
            int barY = ol.headerTop() + 10;
            graphics.fill(barX, barY, barX + barW, barY + 6, 0xFF1E293B);
            int fillW = (int) Math.round(barW * ratio);
            int fillColor = ratio >= this.draft.getOrders().getFullnessThreshold() ? COLOR_ACCENT_ORANGE : COLOR_TEXT_OK;
            if (fillW > 0) {
                graphics.fill(barX, barY, barX + fillW, barY + 6, fillColor);
            }
            graphics.text(this.font, invText, barX + barW + 6, hy, COLOR_TEXT_PRIMARY);
        } else {
            graphics.text(this.font, invText, barX, hy, COLOR_TEXT_PRIMARY);
        }

        // Left Card titles & previews
        int lx = ol.leftCardX() + 6;
        int lw = ol.leftCardW() - 12;
        graphics.text(this.font, "Order Rule & Buyer", lx, ol.cardsTop() + 4, COLOR_ACCENT_ORANGE);

        // Live item icon next to item box
        int itemRowY = ol.cardsTop() + 14 + 37;
        int iconX = lx + lw - 17;
        graphics.fill(iconX - 1, itemRowY - 1, iconX + 17, itemRowY + 17, 0xFF141824);
        graphics.outline(iconX - 1, itemRowY - 1, 18, 18, COLOR_GLASS_CARD_BORDER);
        ItemStack preview = resolvePreviewItemStack();
        if (!preview.isEmpty()) {
            graphics.item(preview, iconX, itemRowY);
        }

        // Live /orders <buyer> preview
        int previewY = ol.cardsTop() + 14 + 93;
        if (previewY + 10 <= ol.cardsBottom()) {
            List<String> targets = this.draft.getOrders().getTargetPlayers();
            String pending = MacalotonConfigValidator.normalizeOrdersTargetBuyer(this.ordersTargetInputText);
            String buyerPreview = !targets.isEmpty() ? targets.get(0) : pending;
            String cmdPreview = buyerPreview.isBlank() ? "/orders (global match)" : ("/orders " + buyerPreview);
            graphics.text(this.font, this.font.plainSubstrByWidth("Cmd: " + cmdPreview, lw), lx, previewY, COLOR_TEXT_MUTED);
        }

        // Right Card titles & Last Run box
        int rx = ol.rightCardX() + 6;
        int rw = ol.rightCardW() - 12;
        graphics.text(this.font, "Automation & Timing", rx, ol.cardsTop() + 4, COLOR_ACCENT_VIOLET);

        int lastRunY = ol.cardsTop() + 14 + 93;
        if (lastRunY + 10 <= ol.cardsBottom()) {
            String lastRun = nav != null ? nav.getLastRunStatus() : "Never";
            long cd = nav != null ? nav.getCooldownRemainingSeconds() : 0L;
            String line = cd > 0 ? ("CD " + cd + "s | " + lastRun) : ("Last: " + lastRun);
            graphics.text(this.font, this.font.plainSubstrByWidth(line, rw), rx, lastRunY, COLOR_TEXT_MUTED);
        }
    }

    private ItemStack resolvePreviewItemStack() {
        List<String> tokens = MacalotonConfigValidator.parseCommaSeparatedTokens(this.ordersItemsText);
        if (tokens.isEmpty()) {
            return ItemStack.EMPTY;
        }
        String first = tokens.get(0).trim().toLowerCase(Locale.ROOT);
        Identifier id = Identifier.tryParse(first.contains(":") ? first : ("minecraft:" + first));
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) {
            return ItemStack.EMPTY;
        }
        return new ItemStack(BuiltInRegistries.ITEM.getValue(id));
    }

    private void renderPageIndicator(GuiGraphicsExtractor graphics, int y, int page, int totalItems, int pageSize) {
        int totalPages = Math.max(1, (int) Math.ceil(totalItems / (double) pageSize));
        if (totalPages > 1) {
            graphics.text(this.font, "Page " + (page + 1) + "/" + totalPages, this.layout.panelLeft() + 148, y, COLOR_TEXT_MUTED);
        }
    }

    private void setStatus(String message, boolean error) {
        this.statusMessage = message == null ? "" : message;
        this.statusError = error;
    }

    private void clearStatus() {
        this.statusMessage = "";
        this.statusError = false;
    }

    private static String onOff(boolean value) {
        return value ? "ON" : "OFF";
    }

    /**
     * Masked text input that obscures characters as '*' and prevents clipboard export of secrets.
     */
    private static final class MaskedEditBox extends EditBox {
        private MaskedEditBox(Font font, int x, int y, int width, int height, Component narration) {
            super(font, x, y, width, height, narration);
            addFormatter((text, offset) -> FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
        }

        @Override
        protected MutableComponent createNarrationMessage() {
            return Component.literal("Masked API secret input");
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (event != null && (event.isCopy() || event.isCut())) {
                return true;
            }
            return super.keyPressed(event);
        }
    }
}
