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

import macaloton.MacalotonRuntime;
import macaloton.config.MacalotonConfig;
import macaloton.config.MacalotonConfigManager;
import macaloton.config.MacalotonConfigValidator;
import macaloton.llm.ProviderHealth;
import macaloton.safety.HookCircuitBreaker;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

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

    private static final int PANEL_WIDTH = 420;
    private static final int PANEL_HEIGHT = 278;
    private static final int OWNERS_PER_PAGE = 5;
    private static final int SECRETS_PER_PAGE = 4;
    private static final int TARGETS_PER_PAGE = 3;

    private static final int COLOR_PANEL_BG = 0xEE0F172A;
    private static final int COLOR_PANEL_BORDER = 0xFF334155;
    private static final int COLOR_TEXT_PRIMARY = 0xFFF8FAFC;
    private static final int COLOR_TEXT_MUTED = 0xFF94A3B8;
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

    private int panelLeft;
    private int panelTop;

    public MacalotonScreen(MacalotonRuntime runtime) {
        super(Component.literal("Macaloton Configuration"));
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.configManager = runtime.getConfigManager();
        this.draft = this.configManager.getConfig().copy();
        syncTextDraftsFromConfig();
        refreshSecretKeys();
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

        this.panelLeft = (this.width - PANEL_WIDTH) / 2;
        this.panelTop = Math.max(12, (this.height - PANEL_HEIGHT) / 2);

        // Top tab bar
        int tabWidth = (PANEL_WIDTH - 24 - 12) / Tab.values().length;
        int tabX = this.panelLeft + 12;
        int tabY = this.panelTop + 26;
        for (Tab tab : Tab.values()) {
            String title = tab == this.activeTab ? "[" + tab.label + "]" : tab.label;
            addRenderableWidget(Button.builder(Component.literal(title), b -> switchTab(tab))
                    .bounds(tabX, tabY, tabWidth, 20)
                    .build());
            tabX += tabWidth + 4;
        }

        int bodyTop = this.panelTop + 56;
        switch (this.activeTab) {
            case GENERAL -> initGeneralTab(bodyTop);
            case OWNERS -> initOwnersTab(bodyTop);
            case SECRETS -> initSecretsTab(bodyTop);
            case ORDERS -> initOrdersTab(bodyTop);
        }

        // Persistent footer buttons
        int footerY = this.panelTop + PANEL_HEIGHT - 28;
        addRenderableWidget(Button.builder(Component.literal("Save"), b -> onSave())
                .bounds(this.panelLeft + 12, footerY, 96, 20)
                .build());
        addRenderableWidget(Button.builder(Component.literal("Reload"), b -> onReload())
                .bounds(this.panelLeft + 114, footerY, 84, 20)
                .build());
        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
                .bounds(this.panelLeft + PANEL_WIDTH - 96, footerY, 84, 20)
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

    private void initGeneralTab(int top) {
        int leftX = this.panelLeft + 14;
        int rightX = this.panelLeft + 218;
        int btnW = 188;

        addRenderableWidget(Button.builder(
                Component.literal("Automation: " + onOff(this.draft.isAutomationEnabled())),
                b -> {
                    this.draft.setAutomationEnabled(!this.draft.isAutomationEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(leftX, top, btnW, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("Whisper Router: " + onOff(this.draft.isWhisperRouterEnabled())),
                b -> {
                    this.draft.setWhisperRouterEnabled(!this.draft.isWhisperRouterEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rightX, top, btnW, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("Shop: " + onOff(this.draft.getShop().isEnabled())),
                b -> {
                    this.draft.getShop().setEnabled(!this.draft.getShop().isEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(leftX, top + 24, btnW, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("Orders: " + onOff(this.draft.getOrders().isEnabled())),
                b -> {
                    this.draft.getOrders().setEnabled(!this.draft.getOrders().isEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rightX, top + 24, btnW, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("HUD Badge: " + onOff(this.draft.isHudEnabled())),
                b -> {
                    this.draft.setHudEnabled(!this.draft.isHudEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(leftX, top + 48, btnW, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("RL Mode: " + this.draft.getRlMode().getDisplayName()),
                b -> {
                    this.draft.setRlMode(this.draft.getRlMode().next());
                    captureCurrentTabInputs();
                    init();
                }).bounds(rightX, top + 48, btnW, 20).build());

        this.tokenBudgetBox = new EditBox(this.font, leftX + 106, top + 76, 120, 18, Component.literal("Token Budget"));
        this.tokenBudgetBox.setMaxLength(16);
        this.tokenBudgetBox.setValue(this.tokenBudgetText == null ? "" : this.tokenBudgetText);
        addRenderableWidget(this.tokenBudgetBox);
    }

    private void initOwnersTab(int top) {
        int leftX = this.panelLeft + 14;
        this.ownerAddBox = new EditBox(this.font, leftX, top, 290, 20, Component.literal("Add Owner Username"));
        this.ownerAddBox.setMaxLength(16);
        this.ownerAddBox.setValue(this.ownerInputText == null ? "" : this.ownerInputText);
        addRenderableWidget(this.ownerAddBox);

        addRenderableWidget(Button.builder(Component.literal("Add Owner"), b -> addOwnerFromBox())
                .bounds(leftX + 296, top, 94, 20)
                .build());

        List<String> owners = new ArrayList<>(this.draft.getOwnerUsernames());
        int totalPages = Math.max(1, (int) Math.ceil(owners.size() / (double) OWNERS_PER_PAGE));
        this.ownersPage = Math.max(0, Math.min(this.ownersPage, totalPages - 1));

        int start = this.ownersPage * OWNERS_PER_PAGE;
        int end = Math.min(owners.size(), start + OWNERS_PER_PAGE);
        int rowY = top + 30;
        for (int i = start; i < end; i++) {
            String owner = owners.get(i);
            addRenderableWidget(Button.builder(Component.literal("Remove"), b -> {
                captureCurrentTabInputs();
                List<String> next = new ArrayList<>(this.draft.getOwnerUsernames());
                next.remove(owner);
                this.draft.setOwnerUsernames(next);
                clearStatus();
                init();
            }).bounds(this.panelLeft + PANEL_WIDTH - 86, rowY, 72, 18).build());
            rowY += 24;
        }

        addPageControls(top + 158, this.ownersPage, totalPages, p -> {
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

    private void initSecretsTab(int top) {
        int totalPages = Math.max(1, (int) Math.ceil(this.secretKeys.size() / (double) SECRETS_PER_PAGE));
        this.secretsPage = Math.max(0, Math.min(this.secretsPage, totalPages - 1));

        int start = this.secretsPage * SECRETS_PER_PAGE;
        int end = Math.min(this.secretKeys.size(), start + SECRETS_PER_PAGE);
        int rowY = top + 16;
        for (int i = start; i < end; i++) {
            String key = this.secretKeys.get(i);
            MaskedEditBox secretBox = new MaskedEditBox(
                    this.font,
                    this.panelLeft + 152,
                    rowY,
                    184,
                    18,
                    Component.literal("Secret Value")
            );
            secretBox.setMaxLength(256);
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
            }).bounds(this.panelLeft + 342, rowY, 64, 18).build());

            rowY += 32;
        }

        addPageControls(top + 158, this.secretsPage, totalPages, p -> {
            this.secretsPage = p;
            init();
        });
    }

    private void initOrdersTab(int top) {
        int leftX = this.panelLeft + 14;
        addRenderableWidget(Button.builder(
                Component.literal("Orders Enabled: " + onOff(this.draft.getOrders().isEnabled())),
                b -> {
                    this.draft.getOrders().setEnabled(!this.draft.getOrders().isEnabled());
                    captureCurrentTabInputs();
                    init();
                }).bounds(leftX, top, 190, 20).build());

        this.fullnessBoxCheckAndCreate(leftX + 306, top);

        this.ordersItemsBox = new EditBox(this.font, leftX + 74, top + 28, 316, 18, Component.literal("Orders Items"));
        this.ordersItemsBox.setMaxLength(512);
        this.ordersItemsBox.setValue(this.ordersItemsText == null ? "" : this.ordersItemsText);
        addRenderableWidget(this.ordersItemsBox);

        this.targetAddBox = new EditBox(this.font, leftX, top + 54, 286, 20, Component.literal("Add Target Player"));
        this.targetAddBox.setMaxLength(16);
        this.targetAddBox.setValue(this.ordersTargetInputText == null ? "" : this.ordersTargetInputText);
        addRenderableWidget(this.targetAddBox);

        addRenderableWidget(Button.builder(Component.literal("Add Target"), b -> addOrderTargetFromBox())
                .bounds(leftX + 292, top + 54, 98, 20)
                .build());

        List<String> targets = new ArrayList<>(this.draft.getOrders().getTargetPlayers());
        int totalPages = Math.max(1, (int) Math.ceil(targets.size() / (double) TARGETS_PER_PAGE));
        this.targetsPage = Math.max(0, Math.min(this.targetsPage, totalPages - 1));

        int start = this.targetsPage * TARGETS_PER_PAGE;
        int end = Math.min(targets.size(), start + TARGETS_PER_PAGE);
        int rowY = top + 84;
        for (int i = start; i < end; i++) {
            String target = targets.get(i);
            addRenderableWidget(Button.builder(Component.literal("Remove"), b -> {
                captureCurrentTabInputs();
                List<String> next = new ArrayList<>(this.draft.getOrders().getTargetPlayers());
                next.remove(target);
                this.draft.getOrders().setTargetPlayers(next);
                clearStatus();
                init();
            }).bounds(this.panelLeft + PANEL_WIDTH - 86, rowY, 72, 18).build());
            rowY += 22;
        }

        addPageControls(top + 158, this.targetsPage, totalPages, p -> {
            captureCurrentTabInputs();
            this.targetsPage = p;
            init();
        });
    }

    private void fullnessBoxCheckAndCreate(int x, int y) {
        this.ordersFullnessBox = new EditBox(this.font, x, y + 1, 84, 18, Component.literal("Fullness Threshold"));
        this.ordersFullnessBox.setMaxLength(10);
        this.ordersFullnessBox.setValue(this.ordersFullnessText == null ? "" : this.ordersFullnessText);
        addRenderableWidget(this.ordersFullnessBox);
    }

    private void addOrderTargetFromBox() {
        captureCurrentTabInputs();
        String candidate = this.ordersTargetInputText == null ? "" : this.ordersTargetInputText.trim();
        try {
            List<String> next = new ArrayList<>(this.draft.getOrders().getTargetPlayers());
            next.add(candidate);
            List<String> validated = MacalotonConfigValidator.validateOrdersTargetPlayers(next, this.draft.getOwnerUsernames());
            this.draft.getOrders().setTargetPlayers(validated);
            this.ordersTargetInputText = "";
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
        }).bounds(this.panelLeft + 14, y, 64, 18).build();
        prev.active = currentPage > 0;
        addRenderableWidget(prev);

        Button next = Button.builder(Component.literal("Next >"), b -> {
            if (currentPage + 1 < totalPages) {
                onPage.accept(currentPage + 1);
            }
        }).bounds(this.panelLeft + 84, y, 64, 18).build();
        next.active = currentPage + 1 < totalPages;
        addRenderableWidget(next);
    }

    private void onSave() {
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

                this.draft = this.configManager.getConfig().copy();
                syncTextDraftsFromConfig();
                refreshSecretKeys();
                setStatus(savedSecrets ? "Saved config.json and secrets.json" : "Saved config.json", false);
                init();
            } catch (IllegalArgumentException ex) {
                setStatus(ex.getMessage(), true);
            } catch (Exception ex) {
                setStatus("Save failed: " + ex.getClass().getSimpleName(), true);
            }
        });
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
        graphics.fill(this.panelLeft, this.panelTop, this.panelLeft + PANEL_WIDTH, this.panelTop + PANEL_HEIGHT, COLOR_PANEL_BG);
        graphics.outline(this.panelLeft, this.panelTop, PANEL_WIDTH, PANEL_HEIGHT, COLOR_PANEL_BORDER);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTicks);

        Font font = this.font;
        graphics.text(font, "Macaloton Configuration", this.panelLeft + 14, this.panelTop + 10, COLOR_ACCENT);
        String verText = this.runtime.getBuildInfo().version();
        graphics.text(font, verText, this.panelLeft + PANEL_WIDTH - font.width(verText) - 14, this.panelTop + 10, COLOR_TEXT_MUTED);

        int bodyTop = this.panelTop + 56;
        switch (this.activeTab) {
            case GENERAL -> renderGeneralLabels(graphics, bodyTop);
            case OWNERS -> renderOwnersLabels(graphics, bodyTop);
            case SECRETS -> renderSecretsLabels(graphics, bodyTop);
            case ORDERS -> renderOrdersLabels(graphics, bodyTop);
        }

        if (!this.statusMessage.isEmpty()) {
            int statusY = this.panelTop + PANEL_HEIGHT - 44;
            int color = this.statusError ? COLOR_TEXT_ERR : COLOR_TEXT_OK;
            String clipped = this.font.plainSubstrByWidth(this.statusMessage, PANEL_WIDTH - 28);
            graphics.text(font, clipped, this.panelLeft + 14, statusY, color);
        }
    }

    private void renderGeneralLabels(GuiGraphicsExtractor graphics, int top) {
        int leftX = this.panelLeft + 14;
        graphics.text(this.font, "Token Budget:", leftX, top + 81, COLOR_TEXT_PRIMARY);

        int statsY = top + 108;
        MacalotonBotState state = this.runtime.resolveBotState();
        graphics.text(this.font, "Bot State: " + state.name(), leftX, statsY, state.getArgbAccent());
        graphics.text(this.font,
                "Tokens Used: " + this.runtime.getTotalTokensUsed() + " / " + this.draft.getTokenBudget(),
                leftX, statsY + 14, COLOR_TEXT_PRIMARY);
        graphics.text(this.font,
                "Shop Spend: " + this.runtime.getShopSpendTotal()
                        + "  |  Effective: Shop=" + onOff(this.draft.isShopEffective())
                        + ", Orders=" + onOff(this.draft.isOrdersEffective()),
                leftX, statsY + 28, COLOR_TEXT_MUTED);
        graphics.text(this.font, summarizeProviderStatus(), leftX, statsY + 42, COLOR_TEXT_MUTED);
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
        return this.font.plainSubstrByWidth("Provider: " + label + " | Failovers: " + totalFailovers, PANEL_WIDTH - 28);
    }

    private void renderOwnersLabels(GuiGraphicsExtractor graphics, int top) {
        List<String> owners = this.draft.getOwnerUsernames();
        if (owners.isEmpty()) {
            graphics.text(this.font, "No allowlisted owners configured.", this.panelLeft + 14, top + 34, COLOR_TEXT_MUTED);
            return;
        }
        int start = this.ownersPage * OWNERS_PER_PAGE;
        int end = Math.min(owners.size(), start + OWNERS_PER_PAGE);
        int rowY = top + 35;
        for (int i = start; i < end; i++) {
            graphics.text(this.font, "- " + owners.get(i), this.panelLeft + 16, rowY, COLOR_TEXT_PRIMARY);
            rowY += 24;
        }
        renderPageIndicator(graphics, top + 163, this.ownersPage, owners.size(), OWNERS_PER_PAGE);
    }

    private void renderSecretsLabels(GuiGraphicsExtractor graphics, int top) {
        graphics.text(this.font,
                "LLM API keys write ONLY to secrets.json (never logged or saved to config.json).",
                this.panelLeft + 14, top, COLOR_TEXT_MUTED);

        if (this.secretKeys.isEmpty()) {
            graphics.text(this.font, "No secret keys defined by configured providers.", this.panelLeft + 14, top + 24, COLOR_TEXT_MUTED);
            return;
        }

        int start = this.secretsPage * SECRETS_PER_PAGE;
        int end = Math.min(this.secretKeys.size(), start + SECRETS_PER_PAGE);
        int rowY = top + 21;
        for (int i = start; i < end; i++) {
            String key = this.secretKeys.get(i);
            String badge = secretStateBadge(key);
            String label = this.font.plainSubstrByWidth(key + " " + badge, 132);
            graphics.text(this.font, label, this.panelLeft + 14, rowY, COLOR_TEXT_PRIMARY);
            rowY += 32;
        }
        renderPageIndicator(graphics, top + 163, this.secretsPage, this.secretKeys.size(), SECRETS_PER_PAGE);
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

    private void renderOrdersLabels(GuiGraphicsExtractor graphics, int top) {
        int leftX = this.panelLeft + 14;
        graphics.text(this.font, "Fullness (0.01-1.0):", leftX + 196, top + 6, COLOR_TEXT_PRIMARY);
        graphics.text(this.font, "Items (IDs):", leftX, top + 33, COLOR_TEXT_PRIMARY);

        List<String> targets = this.draft.getOrders().getTargetPlayers();
        if (targets.isEmpty()) {
            graphics.text(this.font, "No order targets (must be on Owners allowlist).", leftX, top + 89, COLOR_TEXT_MUTED);
        } else {
            int start = this.targetsPage * TARGETS_PER_PAGE;
            int end = Math.min(targets.size(), start + TARGETS_PER_PAGE);
            int rowY = top + 89;
            for (int i = start; i < end; i++) {
                graphics.text(this.font, "Target: " + targets.get(i), leftX + 2, rowY, COLOR_TEXT_PRIMARY);
                rowY += 22;
            }
            renderPageIndicator(graphics, top + 163, this.targetsPage, targets.size(), TARGETS_PER_PAGE);
        }
    }

    private void renderPageIndicator(GuiGraphicsExtractor graphics, int y, int page, int totalItems, int pageSize) {
        int totalPages = Math.max(1, (int) Math.ceil(totalItems / (double) pageSize));
        if (totalPages > 1) {
            graphics.text(this.font, "Page " + (page + 1) + "/" + totalPages, this.panelLeft + 156, y, COLOR_TEXT_MUTED);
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
