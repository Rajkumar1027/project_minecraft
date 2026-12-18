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

package macaloton.config;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates and normalizes Macaloton configuration drafts prior to atomic persistence.
 */
public final class MacalotonConfigValidator {

    public static final int MIN_TOKEN_BUDGET = 1;
    public static final int MAX_TOKEN_BUDGET = 100_000_000;
    public static final double MIN_FULLNESS_THRESHOLD = 0.01;
    public static final double MAX_FULLNESS_THRESHOLD = 1.0;

    private static final Pattern MC_USERNAME = Pattern.compile("^[A-Za-z0-9_]{1,16}$");
    private static final Pattern ITEM_ID = Pattern.compile("^(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+$");

    public record ValidationResult(boolean valid, String errorMessage, MacalotonConfig normalized) {
        public static ValidationResult ok(MacalotonConfig normalized) {
            return new ValidationResult(true, null, normalized);
        }

        public static ValidationResult fail(String message) {
            return new ValidationResult(false, message, null);
        }
    }

    private MacalotonConfigValidator() {
    }

    public static boolean isValidMinecraftUsername(String username) {
        return username != null && MC_USERNAME.matcher(username.trim()).matches();
    }

    public static boolean isValidItemId(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return false;
        }
        return ITEM_ID.matcher(itemId.trim().toLowerCase(Locale.ROOT)).matches();
    }

    public static List<String> parseCommaSeparatedTokens(String raw) {
        List<String> tokens = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return tokens;
        }
        String[] parts = raw.split("[,\\r\\n]+");
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                tokens.add(trimmed);
            }
        }
        return tokens;
    }

    public static int parseTokenBudget(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Token budget must not be empty");
        }
        int parsed;
        try {
            parsed = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Token budget must be a whole integer");
        }
        if (parsed < MIN_TOKEN_BUDGET || parsed > MAX_TOKEN_BUDGET) {
            throw new IllegalArgumentException("Token budget must be between " + MIN_TOKEN_BUDGET + " and " + MAX_TOKEN_BUDGET);
        }
        return parsed;
    }

    public static double parseFullnessThreshold(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Fullness threshold must not be empty");
        }
        double parsed;
        try {
            parsed = Double.parseDouble(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Fullness threshold must be a decimal between 0.01 and 1.0");
        }
        if (Double.isNaN(parsed) || Double.isInfinite(parsed)
                || parsed < MIN_FULLNESS_THRESHOLD || parsed > MAX_FULLNESS_THRESHOLD) {
            throw new IllegalArgumentException("Fullness threshold must be between 0.01 and 1.0");
        }
        return parsed;
    }

    public static List<String> normalizeAndValidateOwners(List<String> rawOwners) {
        List<String> clean = new ArrayList<>();
        Set<String> seenLower = new LinkedHashSet<>();
        if (rawOwners == null) {
            return clean;
        }
        for (String raw : rawOwners) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("Owner username cannot be blank");
            }
            String trimmed = raw.trim();
            if (!isValidMinecraftUsername(trimmed)) {
                throw new IllegalArgumentException("Invalid owner username '" + trimmed + "' (expected 1-16 chars A-Z, 0-9, _)");
            }
            if (seenLower.add(trimmed.toLowerCase(Locale.ROOT))) {
                clean.add(trimmed);
            }
        }
        return clean;
    }

    public static String normalizeOrdersTargetBuyer(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.regionMatches(true, 0, "/orders ", 0, 8)) {
            trimmed = trimmed.substring(8).trim();
        } else if (trimmed.equalsIgnoreCase("/orders")) {
            trimmed = "";
        }
        return trimmed;
    }

    /**
     * Validates order buyer target usernames. Buyers do NOT need to be on the owner allowlist;
     * any valid Minecraft username is accepted (e.g. server shop buyers like "jon").
     */
    public static List<String> validateOrdersTargetPlayers(List<String> rawTargets) {
        List<String> clean = new ArrayList<>();
        Set<String> seenLower = new LinkedHashSet<>();
        if (rawTargets == null) {
            return clean;
        }
        for (String raw : rawTargets) {
            String trimmed = normalizeOrdersTargetBuyer(raw);
            if (trimmed.isBlank()) {
                throw new IllegalArgumentException("Orders target username cannot be blank");
            }
            if (!isValidMinecraftUsername(trimmed)) {
                throw new IllegalArgumentException("Invalid orders target username '" + trimmed + "'");
            }
            String lower = trimmed.toLowerCase(Locale.ROOT);
            if (seenLower.add(lower)) {
                clean.add(trimmed);
            }
        }
        return clean;
    }

    public static List<String> validateOrdersTargetPlayers(List<String> rawTargets, List<String> ignoredOwners) {
        return validateOrdersTargetPlayers(rawTargets);
    }

    public static List<String> normalizeAndValidateItemIds(List<String> rawItems) {
        List<String> clean = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (rawItems == null) {
            return clean;
        }
        for (String raw : rawItems) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("Orders item ID cannot be blank");
            }
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            if (!isValidItemId(normalized)) {
                throw new IllegalArgumentException("Invalid item ID '" + raw.trim() + "'");
            }
            if (seen.add(normalized)) {
                clean.add(normalized);
            }
        }
        return clean;
    }

    /**
     * Appends a single item ID to a comma-separated Orders item list without duplicates.
     */
    public static String appendUniqueItemId(String existingCsv, String rawItemId) {
        if (rawItemId == null || rawItemId.isBlank()) {
            throw new IllegalArgumentException("Item ID cannot be blank");
        }
        String normalizedNew = rawItemId.trim().toLowerCase(Locale.ROOT);
        if (!isValidItemId(normalizedNew)) {
            throw new IllegalArgumentException("Invalid item ID '" + rawItemId.trim() + "'");
        }
        List<String> existing = normalizeAndValidateItemIds(parseCommaSeparatedTokens(existingCsv));
        if (!existing.contains(normalizedNew)) {
            existing.add(normalizedNew);
        }
        return String.join(", ", existing);
    }

    public static ValidationResult validateForSave(MacalotonConfig draft) {
        if (draft == null) {
            return ValidationResult.fail("Configuration cannot be null");
        }
        try {
            MacalotonConfig normalized = draft.copy();
            normalized.setConfigVersion(MacalotonConfig.CURRENT_CONFIG_VERSION);

            List<String> owners = normalizeAndValidateOwners(normalized.getOwnerUsernames());
            normalized.setOwnerUsernames(owners);

            int tokenBudget = normalized.getTokenBudget();
            if (tokenBudget < MIN_TOKEN_BUDGET || tokenBudget > MAX_TOKEN_BUDGET) {
                return ValidationResult.fail("Token budget must be between " + MIN_TOKEN_BUDGET + " and " + MAX_TOKEN_BUDGET);
            }

            double temp = normalized.getTemperature();
            if (Double.isNaN(temp) || Double.isInfinite(temp) || temp < 0.0 || temp > 2.0) {
                return ValidationResult.fail("Temperature must be between 0.0 and 2.0");
            }

            if (normalized.getMaxTokens() <= 0) {
                return ValidationResult.fail("Max tokens must be > 0");
            }

            double hp = normalized.getMinHealthThreshold();
            if (Double.isNaN(hp) || Double.isInfinite(hp) || hp < 0.0 || hp > 20.0) {
                return ValidationResult.fail("Min health threshold must be between 0.0 and 20.0");
            }

            int food = normalized.getMinFoodThreshold();
            if (food < 0 || food > 20) {
                return ValidationResult.fail("Min food threshold must be between 0 and 20");
            }

            MacalotonConfig.OrdersConfig orders = normalized.getOrders();
            List<String> cleanTargets = validateOrdersTargetPlayers(orders.getTargetPlayers(), owners);
            orders.setTargetPlayers(cleanTargets);

            List<String> cleanItems = normalizeAndValidateItemIds(orders.getItems());
            orders.setItems(cleanItems);

            double fullness = orders.getFullnessThreshold();
            if (Double.isNaN(fullness) || Double.isInfinite(fullness)
                    || fullness < MIN_FULLNESS_THRESHOLD || fullness > MAX_FULLNESS_THRESHOLD) {
                return ValidationResult.fail("Orders fullnessThreshold must be between 0.01 and 1.0");
            }
            orders.setClickDelayTicks(orders.getClickDelayTicks());
            orders.setCooldownSeconds(orders.getCooldownSeconds());

            return ValidationResult.ok(normalized);
        } catch (IllegalArgumentException e) {
            return ValidationResult.fail(e.getMessage());
        }
    }
}
