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

package macaloton;

import macaloton.Macaloton;
import macaloton.api.event.events.ChatEvent;
import macaloton.api.event.events.TickEvent;
import macaloton.api.event.events.WorldEvent;
import macaloton.api.event.events.type.EventState;
import macaloton.api.event.listener.AbstractGameEventListener;
import macaloton.api.event.listener.IGameEventListener;
import macaloton.api.pathing.goals.Goal;
import macaloton.api.process.IMacalotonProcess;
import macaloton.api.utils.Helper;
import macaloton.config.MacalotonConfig;
import macaloton.config.MacalotonConfigManager;
import macaloton.diagnostics.BuildMetadata;
import macaloton.diagnostics.MacalotonDiagnosticLog;
import macaloton.freecam.FreecamController;
import macaloton.gui.MacalotonBotState;
import macaloton.gui.MacalotonKeybinds;
import macaloton.gui.MacalotonScreen;
import macaloton.llm.LlmCommandPlan;
import macaloton.llm.LlmRouter;
import macaloton.safety.CommandGuardrail;
import macaloton.safety.HookCircuitBreaker;
import macaloton.safety.SafetyMonitor;
import macaloton.safety.SurvivalFailsafe;
import macaloton.orders.OrdersNavigator;
import macaloton.shop.ShopNavigator;
import macaloton.state.MacalotonStateProvider;
import macaloton.whisper.WhisperParser;
import macaloton.state.MacalotonStateSnapshot;
import macaloton.state.StateEventHistory;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static macaloton.api.command.IMacalotonChatControl.FORCE_COMMAND_PREFIX;

/**
 * Coordinates Macaloton runtime config, async LLM whisper routing, and client-thread execution.
 */
public class MacalotonRuntime {

    private static final Logger LOGGER = LoggerFactory.getLogger("Macaloton");

    private static final long ECHO_GUARD_TTL_MS = 15_000L;
    private static final int MAX_WHISPER_REPLY_LENGTH = 200;
    public static final int MAX_INCOMING_WHISPER_LENGTH = 2048;

    public enum WhisperAction {
        IGNORE,
        KILL_SWITCH,
        ROUTE_LLM
    }

    private final Macaloton macaloton;
    private final Minecraft mc;
    private final BuildMetadata.Info buildInfo;
    private final MacalotonDiagnosticLog diagnosticLog;
    private final MacalotonConfigManager configManager;
    private final LlmRouter llmRouter;
    private final SafetyMonitor safetyMonitor = new SafetyMonitor();
    private final StateEventHistory stateEventHistory = new StateEventHistory();
    private final ShopNavigator shopNavigator;
    private final OrdersNavigator ordersNavigator = new OrdersNavigator();
    private final AtomicBoolean disconnectInFlight = new AtomicBoolean(false);
    private final Map<String, Long> recentOutgoingReplies = new ConcurrentHashMap<>();

    public MacalotonRuntime(Macaloton macaloton, Minecraft mc, Path gameDir) {
        this.macaloton = Objects.requireNonNull(macaloton, "macaloton");
        this.mc = Objects.requireNonNull(mc, "mc");
        this.buildInfo = BuildMetadata.resolve();
        this.diagnosticLog = MacalotonDiagnosticLog.initializeGlobal(gameDir);
        this.diagnosticLog.logStartup(this.buildInfo);
        LOGGER.info("Macaloton started: version={} buildId={}", this.buildInfo.version(), this.buildInfo.buildId());

        this.configManager = new MacalotonConfigManager(gameDir);
        this.configManager.loadOrCreate();
        logConfigLoadDiagnostics();
        this.llmRouter = new LlmRouter(this.configManager);
        this.shopNavigator = new ShopNavigator(gameDir);
    }

    public BuildMetadata.Info getBuildInfo() {
        return buildInfo;
    }

    public MacalotonDiagnosticLog getDiagnosticLog() {
        return diagnosticLog;
    }

    private void logConfigLoadDiagnostics() {
        this.diagnosticLog.logConfigLoad(
                this.configManager.getConfigLoadState(),
                this.configManager.getLastSecretsError() != null,
                this.configManager.getValidationWarnings().size()
        );
    }

    public MacalotonConfigManager getConfigManager() {
        return configManager;
    }

    public LlmRouter getLlmRouter() {
        return llmRouter;
    }

    public SafetyMonitor getSafetyMonitor() {
        return safetyMonitor;
    }

    public StateEventHistory getStateEventHistory() {
        return stateEventHistory;
    }

    public ShopNavigator getShopNavigator() {
        return shopNavigator;
    }

    public OrdersNavigator getOrdersNavigator() {
        return ordersNavigator;
    }

    public MacalotonStateSnapshot captureStateSnapshot() {
        return MacalotonStateProvider.capture(this.mc, this.macaloton, this, this.stateEventHistory);
    }

    public long getTotalTokensUsed() {
        return this.llmRouter.getTotalTokensUsed();
    }

    public long getShopSpendTotal() {
        return this.shopNavigator == null ? 0L : this.shopNavigator.getSessionSpendTotal();
    }

    public MacalotonBotState resolveBotState() {
        if (this.ordersNavigator != null && this.ordersNavigator.isActive()) {
            return MacalotonBotState.ORDERS;
        }
        if (this.shopNavigator != null && this.shopNavigator.isActive()) {
            return MacalotonBotState.MAINTENANCE;
        }
        if (this.macaloton.getMaintenanceProcess() != null && this.macaloton.getMaintenanceProcess().isMaintainingVisualLock()) {
            return MacalotonBotState.MAINTENANCE;
        }
        Optional<IMacalotonProcess> active = this.macaloton.getPathingControlManager().mostRecentInControl();
        if (active.isEmpty() && !this.macaloton.getPathingBehavior().isPathing()) {
            return MacalotonBotState.IDLE;
        }
        String procName = active.map(p -> p.getClass().getSimpleName()).orElse("");
        return switch (procName) {
            case "OrdersDepositProcess" -> MacalotonBotState.ORDERS;
            case "BreathRecoveryProcess" -> MacalotonBotState.BREATH;
            case "MineProcess" -> MacalotonBotState.MINING;
            case "BuilderProcess" -> MacalotonBotState.BUILDING;
            case "MaintenanceProcess", "InventoryPauserProcess" -> MacalotonBotState.MAINTENANCE;
            case "BackfillProcess" -> MacalotonBotState.SURVIVAL;
            default -> MacalotonBotState.DELIVERING;
        };
    }

    public boolean toggleFreecam() {
        return setFreecamEnabled(!FreecamController.get().isActive());
    }

    public boolean setFreecamEnabled(boolean enabled) {
        FreecamController fc = FreecamController.get();
        if (!enabled) {
            fc.disable();
            return false;
        }
        if (this.mc == null || this.mc.player == null || this.mc.level == null) {
            fc.disable();
            return false;
        }
        if (!fc.isActive()) {
            LocalPlayer p = this.mc.player;
            String dimKey = this.mc.level.dimension().identifier().toString();
            fc.enable(
                    p.getX(),
                    p.getEyeY(),
                    p.getZ(),
                    p.getYRot(),
                    p.getXRot(),
                    Macaloton.settings().freecamSpeed.value,
                    p.hurtTime,
                    dimKey
            );
        }
        return fc.isActive();
    }

    public void openConfigScreen() {
        Runnable open = () -> {
            if (this.mc != null && this.mc.gui != null) {
                this.mc.gui.setScreen(new MacalotonScreen(this));
            }
        };
        if (this.mc != null) {
            this.mc.execute(open);
        }
    }

    public IGameEventListener createGameEventListener() {
        return new AbstractGameEventListener() {
            @Override
            public void onTick(TickEvent event) {
                if (event.getType() == TickEvent.Type.IN) {
                    evaluateSurvivalFailsafe();
                    HookCircuitBreaker.global().runGuarded("MacalotonRuntime.shop", () -> {
                        if (shopNavigator != null) {
                            shopNavigator.tick(mc, macaloton, MacalotonRuntime.this);
                        }
                    });
                    HookCircuitBreaker.global().runGuarded("MacalotonRuntime.orders", () -> {
                        if (ordersNavigator != null) {
                            ordersNavigator.tick(mc, macaloton, MacalotonRuntime.this);
                        }
                    });
                    HookCircuitBreaker.global().runGuarded("MacalotonRuntime.gui", () -> {
                        if (mc.player != null && mc.level != null && mc.gui != null && mc.gui.screen() == null) {
                            while (MacalotonKeybinds.consumeOpenGuiPress()) {
                                mc.gui.setScreen(new MacalotonScreen(MacalotonRuntime.this));
                            }
                            while (MacalotonKeybinds.consumeFreecamPress()) {
                                toggleFreecam();
                            }
                        } else {
                            while (MacalotonKeybinds.consumeOpenGuiPress()) {
                                // drain queued clicks while another screen is open
                            }
                            while (MacalotonKeybinds.consumeFreecamPress()) {
                                // drain queued freecam presses while another screen is open
                            }
                        }
                    });
                    HookCircuitBreaker.global().runGuarded("MacalotonRuntime.freecam", () -> {
                        FreecamController fc = FreecamController.get();
                        if (fc.isActive()) {
                            String dimKey = mc.level != null ? mc.level.dimension().identifier().toString() : "";
                            boolean disabled = fc.checkAutoDisable(
                                    mc.player != null,
                                    mc.level != null,
                                    mc.player == null || mc.player.isDeadOrDying(),
                                    Macaloton.settings().freecamDisableOnDamage.value,
                                    mc.player != null ? mc.player.hurtTime : 0,
                                    dimKey
                            );
                            if (!disabled) {
                                boolean guiOpen = mc.gui != null && mc.gui.screen() != null;
                                if (guiOpen || mc.options == null) {
                                    fc.clearInputs();
                                } else {
                                    fc.captureInputs(
                                            mc.options.keyUp.isDown(),
                                            mc.options.keyDown.isDown(),
                                            mc.options.keyLeft.isDown(),
                                            mc.options.keyRight.isDown(),
                                            mc.options.keyJump.isDown(),
                                            mc.options.keyShift.isDown()
                                    );
                                }
                                fc.tick(Macaloton.settings().freecamSmoothFactor.value, guiOpen);
                            }
                        }
                    });
                } else {
                    FreecamController.get().disable();
                }
            }

            @Override
            public void onWorldEvent(WorldEvent event) {
                HookCircuitBreaker.global().runGuarded("MacalotonRuntime.world", () -> {
                    FreecamController.get().disable();
                    if (event != null && event.getState() == EventState.POST) {
                        disconnectInFlight.set(false);
                    }
                });
            }
        };
    }

    public void reloadConfig() {
        this.llmRouter.bumpGeneration();
        this.configManager.loadOrCreate();
        logConfigLoadDiagnostics();
        this.llmRouter.resetHealthForReload();
        if (this.shopNavigator != null) {
            this.shopNavigator.loadOrCreateConfig();
        }
    }

    public String setSafetyEnabled(boolean enabled) {
        MacalotonConfig cfg = this.configManager.getConfig();
        cfg.setSafetyEnabled(enabled);
        try {
            this.configManager.saveConfig(cfg);
        } catch (IOException e) {
            return e.getMessage();
        }
        return null;
    }

    private boolean hasActiveTask() {
        return this.macaloton.getPathingBehavior().isPathing()
                || this.macaloton.getPathingControlManager().mostRecentInControl().isPresent();
    }

    public static boolean shouldEvaluateSurvivalFailsafe(MacalotonConfig config, boolean hasActiveTask) {
        return config != null && config.isAutomationEnabled() && config.isSafetyEnabled() && hasActiveTask;
    }

    public static boolean isKillSwitchCommand(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return false;
        }
        String normalized = WhisperParser.stripFormattingCodes(rawBody).trim().replaceAll("\\s+", " ");
        while (normalized.startsWith("#") || normalized.startsWith("/")) {
            normalized = normalized.substring(1).trim();
        }
        return "macaloton stop".equalsIgnoreCase(normalized);
    }

    /**
     * Classifies an incoming whisper strictly in safety priority order:
     * world/player presence -> non-blank & length guard -> owner check -> kill switch -> automation/router enablement.
     */
    public static WhisperAction classifyIncomingWhisper(
            boolean hasPlayerAndLevel,
            MacalotonConfig config,
            String sender,
            String body
    ) {
        if (!hasPlayerAndLevel || sender == null || sender.isBlank() || body == null || body.isBlank()) {
            return WhisperAction.IGNORE;
        }
        String cleanSender = WhisperParser.stripFormattingCodes(sender).trim();
        String trimmedBody = WhisperParser.stripFormattingCodes(body).trim();
        if (cleanSender.isEmpty() || trimmedBody.isEmpty() || trimmedBody.length() > MAX_INCOMING_WHISPER_LENGTH) {
            return WhisperAction.IGNORE;
        }
        if (config == null || config.getOwnerUsernames().isEmpty() || !config.isOwner(cleanSender)) {
            return WhisperAction.IGNORE;
        }
        if (isKillSwitchCommand(trimmedBody)) {
            return WhisperAction.KILL_SWITCH;
        }
        if (!config.isAutomationEnabled() || !config.isWhisperRouterEnabled()) {
            return WhisperAction.IGNORE;
        }
        return WhisperAction.ROUTE_LLM;
    }

    /**
     * Unconditional emergency stop usable at any time (even while automation is disabled or hooks have tripped).
     */
    public void triggerKillSwitch() {
        try {
            this.llmRouter.bumpGeneration();
        } catch (Throwable ignored) {
        }
        try {
            this.macaloton.getPathingControlManager().cancelEverything();
        } catch (Throwable t) {
            HookCircuitBreaker.global().recordFailure("MacalotonRuntime.killSwitch", t);
        }
        try {
            this.macaloton.getPathingBehavior().cancelEverything();
        } catch (Throwable t) {
            HookCircuitBreaker.global().recordFailure("MacalotonRuntime.killSwitch", t);
        }
        try {
            this.macaloton.getInputOverrideHandler().clearAllKeys();
        } catch (Throwable t) {
            HookCircuitBreaker.global().recordFailure("MacalotonRuntime.killSwitch", t);
        }
        try {
            if (this.shopNavigator != null) {
                this.shopNavigator.abortOnKillSwitch(this.mc);
            }
            if (this.ordersNavigator != null) {
                this.ordersNavigator.abortOnKillSwitch(this.mc);
            }
            if (this.macaloton.getMaintenanceProcess() != null) {
                this.macaloton.getMaintenanceProcess().clearSavedResume();
                this.macaloton.getMaintenanceProcess().restoreDisplacedState();
            }
            LocalPlayer player = this.mc.player;
            if (player != null && player.containerMenu != player.inventoryMenu) {
                player.closeContainer();
            }
        } catch (Throwable t) {
            HookCircuitBreaker.global().recordFailure("MacalotonRuntime.killSwitch", t);
        }
    }

    private void evaluateSurvivalFailsafe() {
        HookCircuitBreaker.global().runGuarded("MacalotonRuntime.failsafe", () -> {
            LocalPlayer player = this.mc.player;
            ClientLevel level = this.mc.level;
            if (player == null || level == null || player.isDeadOrDying() || this.disconnectInFlight.get()) {
                return;
            }
            MacalotonConfig config = this.configManager.getConfig();
            if (!shouldEvaluateSurvivalFailsafe(config, hasActiveTask())) {
                return;
            }
            SurvivalFailsafe.PlayerSnapshot snapshot = new SurvivalFailsafe.PlayerSnapshot(
                    player.getHealth(),
                    player.getFoodData().getFoodLevel(),
                    player.isInLava(),
                    player.getY(),
                    level.getMinY(),
                    player.isCreative() || player.isSpectator()
            );
            Optional<String> trigger = SurvivalFailsafe.evaluate(snapshot, config);
            trigger.ifPresent(this::triggerEmergencyDisconnect);
        });
    }

    private void triggerEmergencyDisconnect(String reason) {
        if (!this.disconnectInFlight.compareAndSet(false, true)) {
            return;
        }
        this.safetyMonitor.recordFailsafeTrigger(reason);
        Runnable action = () -> performEmergencyDisconnect(reason);
        if (this.mc.isSameThread()) {
            action.run();
        } else {
            this.mc.execute(action);
        }
    }

    private void performEmergencyDisconnect(String reason) {
        this.llmRouter.bumpGeneration();
        if (this.shopNavigator != null) {
            this.shopNavigator.abortOnKillSwitch(this.mc);
        }
        if (this.ordersNavigator != null) {
            this.ordersNavigator.abortOnKillSwitch(this.mc);
        }
        if (this.macaloton.getMaintenanceProcess() != null) {
            this.macaloton.getMaintenanceProcess().clearSavedResume();
            this.macaloton.getMaintenanceProcess().restoreDisplacedState();
        }
        this.macaloton.getPathingBehavior().cancelEverything();
        this.macaloton.getInputOverrideHandler().clearAllKeys();
        Helper.HELPER.logDirect("Macaloton safety disconnect: " + reason, ChatFormatting.RED);
        if (this.mc.level != null) {
            this.mc.disconnectFromWorld(Component.literal("[Macaloton Safety] " + reason));
        }
    }

    /**
     * Handles an incoming whisper if it originates from a configured owner username.
     */
    public void onIncomingWhisper(String sender, String body) {
        boolean hasWorld = this.mc.player != null && this.mc.level != null;
        MacalotonConfig config = this.configManager.getConfig();
        WhisperAction action = classifyIncomingWhisper(hasWorld, config, sender, body);
        if (action == WhisperAction.IGNORE) {
            return;
        }
        String trimmedSender = sender.trim();
        if (action == WhisperAction.KILL_SWITCH) {
            Runnable kill = () -> {
                triggerKillSwitch();
                sendWhisperReply(trimmedSender, "Macaloton stopped.");
            };
            if (this.mc.isSameThread()) {
                kill.run();
            } else {
                this.mc.execute(kill);
            }
            return;
        }

        HookCircuitBreaker.global().runGuarded("MacalotonRuntime.whisper", () -> {
            String trimmedBody = body.trim();
            if (isRecentOutgoingReply(trimmedSender, trimmedBody)) {
                return;
            }
            String prompt = buildPrompt(trimmedSender, trimmedBody);
            this.llmRouter.routeAsync(prompt).whenComplete((outcome, err) -> {
                if (err != null) {
                    HookCircuitBreaker.global().recordFailure("LlmRouter", err);
                    return;
                }
                if (outcome == null || outcome.status() == LlmRouter.OutcomeStatus.SUPERSEDED) {
                    return;
                }
                this.mc.execute(() -> applyOutcomeOnClientThread(trimmedSender, outcome));
            });
        });
    }

    private void applyOutcomeOnClientThread(String ownerSender, LlmRouter.RouteOutcome outcome) {
        HookCircuitBreaker.global().runGuarded("MacalotonRuntime.whisper", () -> {
            if (this.mc.player == null || this.mc.level == null) {
                return;
            }
            MacalotonConfig cfg = this.configManager.getConfig();
            if (cfg == null || !cfg.isAutomationEnabled() || !cfg.isWhisperRouterEnabled() || !cfg.isOwner(ownerSender)) {
                return;
            }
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
            List<String> blocked = new ArrayList<>();
            for (String command : plan.getCommands()) {
                if (command == null || command.isBlank()) {
                    continue;
                }
                CommandGuardrail.Decision decision = CommandGuardrail.evaluate(command, cfg);
                if (decision.allowed()) {
                    this.macaloton.getGameEventHandler().onSendChatMessage(new ChatEvent(FORCE_COMMAND_PREFIX + decision.normalizedCommand()));
                } else {
                    this.safetyMonitor.recordBlockedCommand(command, decision.reason());
                    blocked.add(decision.normalizedCommand().isEmpty() ? command : decision.normalizedCommand());
                    Helper.HELPER.logDirect("Blocked unsafe LLM command '" + command + "': " + decision.reason(), ChatFormatting.YELLOW);
                }
            }
            if (!blocked.isEmpty()) {
                String warning = "Blocked unsafe command(s): " + String.join(", ", blocked);
                if (!plan.getReply().isBlank()) {
                    warning = warning + " | " + plan.getReply();
                }
                sendWhisperReply(ownerSender, warning);
            } else if (!plan.getReply().isBlank()) {
                sendWhisperReply(ownerSender, plan.getReply());
            }
        });
    }

    private String buildPrompt(String sender, String whisperBody) {
        MacalotonStateSnapshot snapshot = captureStateSnapshot();
        StringBuilder sb = new StringBuilder();
        sb.append("Owner '").append(sender).append("' whispered: ").append(whisperBody);
        sb.append('\n').append(snapshot.toPromptSummary());
        return sb.toString();
    }

    private void sendWhisperReply(String targetPlayer, String rawReply) {
        try {
            LocalPlayer player = this.mc.player;
            if (player == null || player.connection == null || targetPlayer == null || targetPlayer.isBlank()) {
                return;
            }
            String safeTarget = targetPlayer.replaceAll("[\\r\\n\\s]+", "");
            if (safeTarget.isEmpty()) {
                return;
            }
            String sanitized = sanitizeWhisperText(rawReply);
            if (sanitized.isEmpty()) {
                return;
            }
            recordOutgoingReply(safeTarget, sanitized);
            player.connection.sendCommand("msg " + safeTarget + " " + sanitized);
        } catch (Throwable t) {
            HookCircuitBreaker.global().recordFailure("MacalotonRuntime.whisperReply", t);
        }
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
