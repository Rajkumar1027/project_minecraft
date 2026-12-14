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

package macaloton.shop;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Configurable server /shop navigation paths, spending caps, and item allowlist persisted in {@code config/macaloton/shop.json}.
 */
public class ShopCatalogConfig {

    public static class ClickStep {
        @SerializedName("expectedTitle")
        private String expectedTitle = "";

        @SerializedName("slotIndex")
        private int slotIndex = 0;

        @SerializedName("expectedItemId")
        private String expectedItemId = "";

        @SerializedName("expectedDisplayName")
        private String expectedDisplayName = "";

        public ClickStep() {
        }

        public ClickStep(String expectedTitle, int slotIndex, String expectedItemId, String expectedDisplayName) {
            this.expectedTitle = expectedTitle == null ? "" : expectedTitle;
            this.slotIndex = slotIndex;
            this.expectedItemId = expectedItemId == null ? "" : expectedItemId;
            this.expectedDisplayName = expectedDisplayName == null ? "" : expectedDisplayName;
        }

        public String getExpectedTitle() {
            return expectedTitle == null ? "" : expectedTitle;
        }

        public int getSlotIndex() {
            return slotIndex;
        }

        public String getExpectedItemId() {
            return expectedItemId == null ? "" : expectedItemId;
        }

        public String getExpectedDisplayName() {
            return expectedDisplayName == null ? "" : expectedDisplayName;
        }
    }

    @SerializedName("dryRun")
    private boolean dryRun = false;

    @SerializedName("maxSpendPerRun")
    private long maxSpendPerRun = 100_000L;

    @SerializedName("maxPurchasesPerItemPerRun")
    private int maxPurchasesPerItemPerRun = 16;

    @SerializedName("stepTimeoutTicks")
    private int stepTimeoutTicks = 60;

    @SerializedName("clickCooldownTicks")
    private int clickCooldownTicks = 5;

    @SerializedName("safeHostileRadius")
    private double safeHostileRadius = 12.0;

    @SerializedName("allowedItems")
    private List<String> allowedItems = new ArrayList<>(defaultAllowedItems());

    @SerializedName("clickPaths")
    private Map<String, List<ClickStep>> clickPaths = new LinkedHashMap<>(defaultClickPaths());

    public static List<String> defaultAllowedItems() {
        return Arrays.asList(
                "minecraft:totem_of_undying",
                "minecraft:golden_apple",
                "minecraft:cooked_beef",
                "minecraft:golden_carrot",
                "minecraft:experience_bottle"
        );
    }

    public static Map<String, List<ClickStep>> defaultClickPaths() {
        Map<String, List<ClickStep>> paths = new LinkedHashMap<>();
        paths.put("minecraft:totem_of_undying", Arrays.asList(
                new ClickStep("Shop", 13, "", "Gear Shop"),
                new ClickStep("Gear Shop", 13, "minecraft:totem_of_undying", "Totem of Undying")
        ));
        paths.put("minecraft:golden_apple", Arrays.asList(
                new ClickStep("Shop", 13, "", "Gear Shop"),
                new ClickStep("Gear Shop", 15, "minecraft:golden_apple", "Golden Apple")
        ));
        paths.put("minecraft:experience_bottle", Arrays.asList(
                new ClickStep("Shop", 13, "", "Gear Shop"),
                new ClickStep("Gear Shop", 16, "minecraft:experience_bottle", "Bottle o' Enchanting")
        ));
        paths.put("minecraft:cooked_beef", Arrays.asList(
                new ClickStep("Shop", 14, "", "Food Shop"),
                new ClickStep("Food Shop", 15, "minecraft:cooked_beef", "Cooked Beef")
        ));
        paths.put("minecraft:golden_carrot", Arrays.asList(
                new ClickStep("Shop", 14, "", "Food Shop"),
                new ClickStep("Food Shop", 16, "minecraft:golden_carrot", "Golden Carrot")
        ));
        return paths;
    }

    public static ShopCatalogConfig createDefault() {
        return new ShopCatalogConfig();
    }

    public boolean isDryRun() {
        return dryRun;
    }

    public void setDryRun(boolean dryRun) {
        this.dryRun = dryRun;
    }

    public long getMaxSpendPerRun() {
        return Math.max(0L, maxSpendPerRun);
    }

    public void setMaxSpendPerRun(long maxSpendPerRun) {
        this.maxSpendPerRun = Math.max(0L, maxSpendPerRun);
    }

    public int getMaxPurchasesPerItemPerRun() {
        return Math.max(1, maxPurchasesPerItemPerRun);
    }

    public void setMaxPurchasesPerItemPerRun(int maxPurchasesPerItemPerRun) {
        this.maxPurchasesPerItemPerRun = Math.max(1, maxPurchasesPerItemPerRun);
    }

    public int getStepTimeoutTicks() {
        return Math.max(10, stepTimeoutTicks);
    }

    public void setStepTimeoutTicks(int stepTimeoutTicks) {
        this.stepTimeoutTicks = Math.max(10, stepTimeoutTicks);
    }

    public int getClickCooldownTicks() {
        return Math.max(1, clickCooldownTicks);
    }

    public void setClickCooldownTicks(int clickCooldownTicks) {
        this.clickCooldownTicks = Math.max(1, clickCooldownTicks);
    }

    public double getSafeHostileRadius() {
        return Math.max(0.0, safeHostileRadius);
    }

    public List<String> getAllowedItems() {
        return allowedItems == null ? Collections.emptyList() : Collections.unmodifiableList(allowedItems);
    }

    public boolean isItemAllowed(String itemId) {
        if (itemId == null || itemId.isBlank() || allowedItems == null) {
            return false;
        }
        String norm = itemId.trim().toLowerCase(Locale.ROOT);
        for (String allowed : allowedItems) {
            if (allowed != null && allowed.trim().toLowerCase(Locale.ROOT).equals(norm)) {
                return true;
            }
        }
        return false;
    }

    public List<ClickStep> getClickPath(String itemId) {
        if (itemId == null || itemId.isBlank() || clickPaths == null) {
            return Collections.emptyList();
        }
        String norm = itemId.trim().toLowerCase(Locale.ROOT);
        List<ClickStep> direct = clickPaths.get(norm);
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<String, List<ClickStep>> entry : clickPaths.entrySet()) {
            if (entry.getKey() != null && entry.getKey().trim().toLowerCase(Locale.ROOT).equals(norm)) {
                return entry.getValue() == null ? Collections.emptyList() : entry.getValue();
            }
        }
        return Collections.emptyList();
    }

    public void setClickPaths(Map<String, List<ClickStep>> clickPaths) {
        this.clickPaths = clickPaths == null ? new LinkedHashMap<>() : new LinkedHashMap<>(clickPaths);
    }
}
