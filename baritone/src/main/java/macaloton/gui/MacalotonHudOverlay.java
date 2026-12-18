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
import macaloton.freecam.FreecamController;
import macaloton.safety.HookCircuitBreaker;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Locale;

/**
 * Compact 2D corner HUD badge showing Macaloton state, RL mode, and token budget.
 * Never displays secrets, player names, or chat content.
 */
public final class MacalotonHudOverlay {

    private static final int MARGIN_X = 6;
    private static final int MARGIN_Y = 6;
    private static final int PADDING_X = 6;
    private static final int PADDING_Y = 5;
    private static final int BG_COLOR = 0xB80F172A;
    private static final int BORDER_COLOR = 0xFF334155;
    private static final int PRIMARY_TEXT_COLOR = 0xFFF8FAFC;
    private static final int SECONDARY_TEXT_COLOR = 0xFFCBD5E1;

    public record HudBadgeLines(String primaryLine, String secondaryLine, MacalotonBotState state) {
    }

    private MacalotonHudOverlay() {
    }

    public static HudBadgeLines formatBadgeLines(
            MacalotonBotState state,
            MacalotonConfig.RlMode rlMode,
            long tokensUsed,
            int tokenBudget
    ) {
        return formatBadgeLines(state, rlMode, tokensUsed, tokenBudget, false);
    }

    public static HudBadgeLines formatBadgeLines(
            MacalotonBotState state,
            MacalotonConfig.RlMode rlMode,
            long tokensUsed,
            int tokenBudget,
            boolean freecamActive
    ) {
        MacalotonBotState safeState = state == null ? MacalotonBotState.IDLE : state;
        MacalotonConfig.RlMode safeRlMode = rlMode == null ? MacalotonConfig.RlMode.OFF : rlMode;
        long safeUsed = Math.max(0L, tokensUsed);
        int safeBudget = Math.max(1, tokenBudget);

        String primary = "MACALOTON | " + safeState.name() + (freecamActive ? " | FREECAM" : "");
        String secondary = String.format(
                Locale.ROOT,
                "RL:%s | TOK:%d/%d",
                safeRlMode.name(),
                safeUsed,
                safeBudget
        );
        return new HudBadgeLines(primary, secondary, safeState);
    }

    public static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        if (graphics == null) {
            return;
        }
        HookCircuitBreaker.global().runGuarded("MacalotonHud", () -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.font == null) {
                return;
            }
            IMacaloton primary = MacalotonAPI.getProvider().getPrimaryMacaloton();
            if (!(primary instanceof Macaloton instance)) {
                return;
            }
            MacalotonRuntime runtime = instance.getMacalotonRuntime();
            if (runtime == null) {
                return;
            }
            MacalotonConfig cfg = runtime.getConfigManager().getConfig();
            if (cfg == null || !cfg.isHudEnabled()) {
                return;
            }

            HudBadgeLines lines = formatBadgeLines(
                    runtime.resolveBotState(),
                    cfg.getRlMode(),
                    runtime.getTotalTokensUsed(),
                    cfg.getTokenBudget(),
                    FreecamController.get().isActive()
            );

            Font font = mc.font;
            int contentWidth = Math.max(font.width(lines.primaryLine()), font.width(lines.secondaryLine()));
            int boxWidth = contentWidth + PADDING_X * 2 + 4;
            int boxHeight = (font.lineHeight * 2) + PADDING_Y * 2 + 3;

            int x1 = MARGIN_X;
            int y1 = MARGIN_Y;
            int x2 = x1 + boxWidth;
            int y2 = y1 + boxHeight;

            graphics.fill(x1, y1, x2, y2, BG_COLOR);
            graphics.outline(x1, y1, boxWidth, boxHeight, BORDER_COLOR);
            graphics.fill(x1 + 1, y1 + 1, x1 + 4, y2 - 1, lines.state().getArgbAccent());

            int textX = x1 + PADDING_X + 3;
            int line1Y = y1 + PADDING_Y;
            int line2Y = line1Y + font.lineHeight + 3;

            graphics.text(font, lines.primaryLine(), textX, line1Y, PRIMARY_TEXT_COLOR);
            graphics.text(font, lines.secondaryLine(), textX, line2Y, SECONDARY_TEXT_COLOR);
        });
    }
}
