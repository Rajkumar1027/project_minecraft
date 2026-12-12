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

package baritone.macaloton;

import baritone.Baritone;
import baritone.api.event.events.ChatEvent;
import baritone.api.pathing.goals.Goal;
import baritone.api.process.IBaritoneProcess;
import baritone.api.utils.Helper;
import baritone.macaloton.config.MacalotonConfig;
import baritone.macaloton.config.MacalotonConfigManager;
import baritone.macaloton.llm.LlmCommandPlan;
import baritone.macaloton.llm.LlmRouter;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static baritone.api.command.IBaritoneChatControl.FORCE_COMMAND_PREFIX;

/**
 * Coordinates Macaloton runtime config, async LLM whisper routing, and client-thread execution.
 */
public class MacalotonRuntime {

    private static final long ECHO_GUARD_TTL_MS = 15_000L;
    private static final int MAX_WHISPER_REPLY_LENGTH = 200;

    private final Baritone baritone;
    private final Minecraft mc;
    private final MacalotonConfigManager configManager;
    private final LlmRouter llmRouter;
    private final Map<String, Long> recentOutgoingReplies = new ConcurrentHashMap<>();

    public MacalotonRuntime(Baritone baritone, Minecraft mc, Path gameDir) {
        this.baritone = Objects.requireNonNull(baritone, "baritone");
        this.mc = Objects.requireNonNull(mc, "mc");
        this.configManager = new MacalotonConfigManager(gameDir);
        this.configManager.loadOrCreate();
        this.llmRouter = new LlmRouter(this.configManager);
    }

    public MacalotonConfigManager getConfigManager() {
        return configManager;
    }

    public LlmRouter getLlmRouter() {
        return llmRouter;
    }

    public void reloadConfig() {
        this.llmRouter.bumpGeneration();
        this.configManager.loadOrCreate();
        this.llmRouter.resetHealthForReload();
    }

    /**
     * Handles an incoming whisper if it originates from a configured owner username.
     */
    public void onIncomingWhisper(String sender, String body) {
        if (sender == null || sender.isBlank() || body == null || body.isBlank()) {
            return;
        }
        MacalotonConfig config = this.configManager.getConfig();
        if (!config.isWhisperRouterEnabled() || !config.isOwner(sender)) {
            return;
        }
        String trimmedBody = body.trim();
        if (isRecentOutgoingReply(sender, trimmedBody)) {
            return;
        }

        String prompt = buildPrompt(sender.trim(), trimmedBody);
        this.llmRouter.routeAsync(prompt).thenAccept(outcome -> {
            if (outcome.status() == LlmRouter.OutcomeStatus.SUPERSEDED) {
                return;
            }
            this.mc.execute(() -> applyOutcomeOnClientThread(sender.trim(), outcome));
        });
    }

    private void applyOutcomeOnClientThread(String ownerSender, LlmRouter.RouteOutcome outcome) {
        if (outcome.generationId() != this.llmRouter.getCurrentGenerationId()) {
            return;
        }
        if (outcome.status() == LlmRouter.OutcomeStatus.FAILED) {
            String err = outcome.error() != null ? outcome.error() : "Unknown LLM error";
            Helper.HELPER.logDirect("Macaloton LLM whisper error: " + err, ChatFormatting.RED);
            sendWhisperReply(ownerSender, "Macaloton error: " + err);
            return;
        }
        LlmCommandPlan plan = outcome.plan();
        if (plan == null) {
            return;
        }
        for (String command : plan.getCommands()) {
            if (command != null && !command.isBlank()) {
                this.baritone.getGameEventHandler().onSendChatMessage(new ChatEvent(FORCE_COMMAND_PREFIX + command));
            }
        }
        if (!plan.getReply().isBlank()) {
            sendWhisperReply(ownerSender, plan.getReply());
        }
    }

    private String buildPrompt(String sender, String whisperBody) {
        LocalPlayer player = this.mc.player;
        StringBuilder sb = new StringBuilder();
        sb.append("Owner '").append(sender).append("' whispered: ").append(whisperBody);
        if (player != null) {
            sb.append("\nPlayer pos: ")
                    .append(player.blockPosition().getX()).append(' ')
                    .append(player.blockPosition().getY()).append(' ')
                    .append(player.blockPosition().getZ());
        }
        Optional<IBaritoneProcess> active = this.baritone.getPathingControlManager().mostRecentInControl();
        Goal goal = this.baritone.getPathingBehavior().getGoal();
        sb.append("\nPathing: ").append(this.baritone.getPathingBehavior().isPathing() ? "active" : "idle");
        active.ifPresent(proc -> sb.append(", process=").append(proc.displayName()));
        if (goal != null) {
            sb.append(", goal=").append(goal);
        }
        return sb.toString();
    }

    private void sendWhisperReply(String targetPlayer, String rawReply) {
        LocalPlayer player = this.mc.player;
        if (player == null || player.connection == null) {
            return;
        }
        String sanitized = sanitizeWhisperText(rawReply);
        if (sanitized.isEmpty()) {
            return;
        }
        recordOutgoingReply(targetPlayer, sanitized);
        player.connection.sendCommand("msg " + targetPlayer + " " + sanitized);
    }

    static String sanitizeWhisperText(String rawReply) {
        if (rawReply == null) {
            return "";
        }
        String singleLine = rawReply.replace('\r', ' ').replace('\n', ' ').trim();
        if (singleLine.length() > MAX_WHISPER_REPLY_LENGTH) {
            return singleLine.substring(0, MAX_WHISPER_REPLY_LENGTH - 3) + "...";
        }
        return singleLine;
    }

    private void recordOutgoingReply(String targetPlayer, String text) {
        long now = System.currentTimeMillis();
        this.recentOutgoingReplies.entrySet().removeIf(e -> e.getValue() < now);
        this.recentOutgoingReplies.put(echoKey(targetPlayer, text), now + ECHO_GUARD_TTL_MS);
    }

    private boolean isRecentOutgoingReply(String sender, String text) {
        long now = System.currentTimeMillis();
        Long expiry = this.recentOutgoingReplies.get(echoKey(sender, text));
        if (expiry == null) {
            return false;
        }
        if (expiry < now) {
            this.recentOutgoingReplies.remove(echoKey(sender, text));
            return false;
        }
        return true;
    }

    private static String echoKey(String player, String text) {
        return player.trim().toLowerCase(Locale.ROOT) + "\n" + text.trim();
    }
}
