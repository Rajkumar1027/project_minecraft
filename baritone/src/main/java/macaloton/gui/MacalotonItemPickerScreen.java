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

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Visual searchable item picker grid (9x6 = 54 items per page) for selecting Orders items.
 */
public class MacalotonItemPickerScreen extends Screen {

    public static final int GRID_COLS = 9;
    public static final int GRID_ROWS = 6;
    public static final int ITEMS_PER_PAGE = GRID_COLS * GRID_ROWS;

    private static final int COLOR_PANEL_BG = 0xEE0F172A;
    private static final int COLOR_PANEL_BORDER = 0xFF334155;
    private static final int COLOR_SLOT_BG = 0xAA1E293B;
    private static final int COLOR_SLOT_HOVER_BG = 0x66FFFFFF;
    private static final int COLOR_SLOT_HOVER_BORDER = 0xFF38BDF8;
    private static final int COLOR_TEXT_PRIMARY = 0xFFF8FAFC;
    private static final int COLOR_TEXT_MUTED = 0xFFCBD5E1;
    private static final int COLOR_ACCENT = 0xFF38BDF8;

    public record PickerItemEntry(String registryId, String displayName) {
    }

    public record PickerLayoutMetrics(
            int screenWidth,
            int screenHeight,
            int panelLeft,
            int panelTop,
            int panelWidth,
            int panelHeight,
            int panelBottom,
            int titleY,
            int searchX,
            int searchY,
            int searchWidth,
            int searchHeight,
            int gridLeft,
            int gridTop,
            int slotSize,
            int footerY,
            int footerHeight
    ) {
        public int gridBottom() {
            return gridTop + (GRID_ROWS * slotSize);
        }

        public int footerBottom() {
            return footerY + footerHeight;
        }
    }

    private record CatalogItem(PickerItemEntry entry, ItemStack stack) {
    }

    private final Screen parentScreen;
    private final Consumer<String> onSelectItemId;
    private final List<CatalogItem> allItems = new ArrayList<>();
    private final List<CatalogItem> filteredItems = new ArrayList<>();

    private String searchQuery = "";
    private int page = 0;

    private EditBox searchBox;
    private Button prevButton;
    private Button nextButton;
    private PickerLayoutMetrics layout;

    public MacalotonItemPickerScreen(Screen parentScreen, Consumer<String> onSelectItemId) {
        super(Component.literal("Select Order Item"));
        this.parentScreen = parentScreen;
        this.onSelectItemId = Objects.requireNonNull(onSelectItemId, "onSelectItemId");
        loadRegistryCatalog();
        applyFilter();
    }

    public static PickerLayoutMetrics computeLayout(int screenWidth, int screenHeight) {
        int safeW = Math.max(220, screenWidth);
        int safeH = Math.max(190, screenHeight);

        int outerMarginY = safeH <= 260 ? 4 : 8;
        int slotSize = safeH <= 265 ? 18 : 20;

        int gridWidth = GRID_COLS * slotSize;
        int panelWidth = Math.min(264, Math.max(gridWidth + 28, safeW - 16));
        int desiredHeight = 40 + (GRID_ROWS * slotSize) + 28;
        int panelHeight = Math.min(desiredHeight, safeH - (outerMarginY * 2));

        int panelLeft = Math.max(4, (safeW - panelWidth) / 2);
        int panelTop = Math.max(outerMarginY, (safeH - panelHeight) / 2);
        int panelBottom = Math.min(safeH - outerMarginY, panelTop + panelHeight);
        panelHeight = panelBottom - panelTop;

        int titleY = panelTop + 6;
        int searchX = panelLeft + 12;
        int searchY = panelTop + 18;
        int searchWidth = panelWidth - 24;
        int searchHeight = 16;

        int gridLeft = panelLeft + (panelWidth - gridWidth) / 2;
        int gridTop = searchY + searchHeight + 5;

        int footerHeight = 18;
        int footerY = panelBottom - footerHeight - 4;

        return new PickerLayoutMetrics(
                safeW,
                safeH,
                panelLeft,
                panelTop,
                panelWidth,
                panelHeight,
                panelBottom,
                titleY,
                searchX,
                searchY,
                searchWidth,
                searchHeight,
                gridLeft,
                gridTop,
                slotSize,
                footerY,
                footerHeight
        );
    }

    public static List<PickerItemEntry> filterItems(List<PickerItemEntry> catalog, String query) {
        if (catalog == null || catalog.isEmpty()) {
            return Collections.emptyList();
        }
        String normalizedQuery = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<PickerItemEntry> result = new ArrayList<>();
        for (PickerItemEntry item : catalog) {
            if (item == null || item.registryId() == null) {
                continue;
            }
            if ("minecraft:air".equalsIgnoreCase(item.registryId())) {
                continue;
            }
            if (normalizedQuery.isEmpty()
                    || item.registryId().toLowerCase(Locale.ROOT).contains(normalizedQuery)
                    || (item.displayName() != null && item.displayName().toLowerCase(Locale.ROOT).contains(normalizedQuery))) {
                result.add(item);
            }
        }
        return result;
    }

    public static <T> List<T> pageSlice(List<T> items, int page, int pageSize) {
        if (items == null || items.isEmpty() || pageSize <= 0) {
            return Collections.emptyList();
        }
        int total = totalPages(items.size(), pageSize);
        int clampedPage = Math.max(0, Math.min(page, total - 1));
        int start = clampedPage * pageSize;
        int end = Math.min(items.size(), start + pageSize);
        return items.subList(start, end);
    }

    public static int totalPages(int itemCount, int pageSize) {
        if (itemCount <= 0 || pageSize <= 0) {
            return 1;
        }
        return Math.max(1, (int) Math.ceil(itemCount / (double) pageSize));
    }

    private void loadRegistryCatalog() {
        this.allItems.clear();
        for (Item item : BuiltInRegistries.ITEM) {
            if (item == null || item == Items.AIR) {
                continue;
            }
            Identifier key = BuiltInRegistries.ITEM.getKey(item);
            if (key == null || "minecraft:air".equals(key.toString())) {
                continue;
            }
            ItemStack stack = new ItemStack(item);
            if (stack.isEmpty()) {
                continue;
            }
            String id = key.toString().toLowerCase(Locale.ROOT);
            String displayName = stack.getHoverName().getString();
            this.allItems.add(new CatalogItem(new PickerItemEntry(id, displayName), stack));
        }
        this.allItems.sort(Comparator.comparing(c -> c.entry().registryId()));
    }

    private void applyFilter() {
        this.filteredItems.clear();
        String normalizedQuery = this.searchQuery == null ? "" : this.searchQuery.trim().toLowerCase(Locale.ROOT);
        for (CatalogItem item : this.allItems) {
            PickerItemEntry entry = item.entry();
            if (normalizedQuery.isEmpty()
                    || entry.registryId().toLowerCase(Locale.ROOT).contains(normalizedQuery)
                    || entry.displayName().toLowerCase(Locale.ROOT).contains(normalizedQuery)) {
                this.filteredItems.add(item);
            }
        }
        int maxPage = totalPages(this.filteredItems.size(), ITEMS_PER_PAGE) - 1;
        this.page = Math.max(0, Math.min(this.page, maxPage));
        updatePaginationButtons();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        clearWidgets();
        this.layout = computeLayout(this.width, this.height);

        this.searchBox = new EditBox(
                this.font,
                this.layout.searchX(),
                this.layout.searchY(),
                this.layout.searchWidth(),
                this.layout.searchHeight(),
                Component.literal("Search Items")
        );
        this.searchBox.setMaxLength(128);
        this.searchBox.setHint(Component.literal("Search item name or ID..."));
        this.searchBox.setValue(this.searchQuery);
        this.searchBox.setResponder(val -> {
            this.searchQuery = val == null ? "" : val;
            this.page = 0;
            applyFilter();
        });
        addRenderableWidget(this.searchBox);
        setInitialFocus(this.searchBox);

        int footerY = this.layout.footerY();
        int footerH = this.layout.footerHeight();
        this.prevButton = Button.builder(Component.literal("< Prev"), b -> {
            if (this.page > 0) {
                this.page--;
                updatePaginationButtons();
            }
        }).bounds(this.layout.panelLeft() + 10, footerY, 54, footerH).build();
        addRenderableWidget(this.prevButton);

        this.nextButton = Button.builder(Component.literal("Next >"), b -> {
            int maxPage = totalPages(this.filteredItems.size(), ITEMS_PER_PAGE) - 1;
            if (this.page < maxPage) {
                this.page++;
                updatePaginationButtons();
            }
        }).bounds(this.layout.panelLeft() + 68, footerY, 54, footerH).build();
        addRenderableWidget(this.nextButton);

        addRenderableWidget(Button.builder(Component.literal("Back"), b -> onClose())
                .bounds(this.layout.panelLeft() + this.layout.panelWidth() - 64, footerY, 54, footerH)
                .build());

        updatePaginationButtons();
    }

    private void updatePaginationButtons() {
        int pages = totalPages(this.filteredItems.size(), ITEMS_PER_PAGE);
        if (this.prevButton != null) {
            this.prevButton.active = this.page > 0;
        }
        if (this.nextButton != null) {
            this.nextButton.active = this.page + 1 < pages;
        }
    }

    @Override
    public void onClose() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gui != null) {
            mc.gui.setScreen(this.parentScreen);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event != null && event.button() == 0 && this.layout != null) {
            int index = findSlotAt(event.x(), event.y());
            if (index >= 0) {
                List<CatalogItem> slice = pageSlice(this.filteredItems, this.page, ITEMS_PER_PAGE);
                if (index < slice.size()) {
                    CatalogItem chosen = slice.get(index);
                    this.onSelectItemId.accept(chosen.entry().registryId());
                    onClose();
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    private int findSlotAt(double mouseX, double mouseY) {
        int slotSize = this.layout.slotSize();
        int gx = this.layout.gridLeft();
        int gy = this.layout.gridTop();
        int gw = GRID_COLS * slotSize;
        int gh = GRID_ROWS * slotSize;
        if (mouseX < gx || mouseX >= gx + gw || mouseY < gy || mouseY >= gy + gh) {
            return -1;
        }
        int col = (int) ((mouseX - gx) / slotSize);
        int row = (int) ((mouseY - gy) / slotSize);
        return row * GRID_COLS + col;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        super.extractBackground(graphics, mouseX, mouseY, partialTicks);
        if (this.layout == null) {
            this.layout = computeLayout(this.width, this.height);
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

        graphics.text(this.font, "Pick Order Item", this.layout.panelLeft() + 12, this.layout.titleY(), COLOR_ACCENT);
        String countText = this.filteredItems.size() + " items";
        graphics.text(
                this.font,
                countText,
                this.layout.panelLeft() + this.layout.panelWidth() - this.font.width(countText) - 12,
                this.layout.titleY(),
                COLOR_TEXT_MUTED
        );

        List<CatalogItem> slice = pageSlice(this.filteredItems, this.page, ITEMS_PER_PAGE);
        int hoveredSlot = findSlotAt(mouseX, mouseY);
        int slotSize = this.layout.slotSize();
        int iconOffset = Math.max(0, (slotSize - 16) / 2);

        for (int i = 0; i < ITEMS_PER_PAGE; i++) {
            int col = i % GRID_COLS;
            int row = i / GRID_COLS;
            int sx = this.layout.gridLeft() + (col * slotSize);
            int sy = this.layout.gridTop() + (row * slotSize);

            graphics.fill(sx + 1, sy + 1, sx + slotSize - 1, sy + slotSize - 1, COLOR_SLOT_BG);
            if (i < slice.size()) {
                CatalogItem item = slice.get(i);
                if (i == hoveredSlot) {
                    graphics.fill(sx + 1, sy + 1, sx + slotSize - 1, sy + slotSize - 1, COLOR_SLOT_HOVER_BG);
                    graphics.outline(sx, sy, slotSize, slotSize, COLOR_SLOT_HOVER_BORDER);
                }
                graphics.item(item.stack(), sx + iconOffset, sy + iconOffset);
            }
        }

        int pages = totalPages(this.filteredItems.size(), ITEMS_PER_PAGE);
        String pageLabel = (this.page + 1) + "/" + pages;
        graphics.text(
                this.font,
                pageLabel,
                this.layout.panelLeft() + 126,
                this.layout.footerY() + 5,
                COLOR_TEXT_PRIMARY
        );

        if (hoveredSlot >= 0 && hoveredSlot < slice.size()) {
            CatalogItem hovered = slice.get(hoveredSlot);
            graphics.setComponentTooltipForNextFrame(
                    this.font,
                    List.of(
                            Component.literal(hovered.entry().displayName()),
                            Component.literal(hovered.entry().registryId()).withStyle(ChatFormatting.GRAY)
                    ),
                    mouseX,
                    mouseY
            );
        }
    }
}
