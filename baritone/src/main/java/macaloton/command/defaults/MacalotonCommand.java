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

package macaloton.command.defaults;

import macaloton.Macaloton;
import macaloton.api.IMacaloton;
import macaloton.api.command.Command;
import macaloton.api.command.argument.IArgConsumer;
import macaloton.api.command.exception.CommandException;
import macaloton.api.command.exception.CommandInvalidTypeException;
import macaloton.api.command.helpers.TabCompleteHelper;
import macaloton.api.pathing.goals.Goal;
import macaloton.api.process.IMacalotonProcess;
import macaloton.MacalotonRuntime;
import macaloton.config.MacalotonConfig;
import macaloton.config.MacalotonConfigManager;
import macaloton.config.MacalotonConfigValidator;
import macaloton.diagnostics.BuildMetadata;
import macaloton.llm.LlmRouter;
import macaloton.llm.ProviderHealth;
import macaloton.orders.OrdersDepositStateMachine;
import macaloton.orders.OrdersNavigator;
import macaloton.safety.HookCircuitBreaker;
import macaloton.safety.SafetyMonitor;
import macaloton.shop.ShopNavigator;
import macaloton.state.MacalotonStateSnapshot;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static macaloton.api.command.IMacalotonChatControl.FORCE_COMMAND_PREFIX;

/**
 * Root command namespace ({@code #macaloton} / {@code /macaloton}) for Macaloton controls.
 */
public class MacalotonCommand extends Command {

    public static final String ROOT_NAME = "macaloton";
    private static final List<String> SUBCOMMANDS = Arrays.asList("help", "status", "safety", "reload", "gui", "freecam", "shop", "orders", "version", "commands", "stop");

    public MacalotonCommand(IMacaloton macaloton) {
        super(macaloton, ROOT_NAME);
    }

    /**
     * Returns true when {@code commandWithoutLeadingSlash} targets the {@code macaloton} root command.
     */
    public static boolean isRootCommand(String commandWithoutLeadingSlash) {
        if (commandWithoutLeadingSlash == null) {
            return false;
        }
        String trimmed = commandWithoutLeadingSlash.trim();
        if (trimmed.equalsIgnoreCase(ROOT_NAME)) {
            return true;
        }
        return trimmed.length() > ROOT_NAME.length()
                && trimmed.regionMatches(true, 0, ROOT_NAME, 0, ROOT_NAME.length())
                && Character.isWhitespace(trimmed.charAt(ROOT_NAME.length()));
    }

    /**
     * Returns true when a chat box input prefix is {@code /macaloton} or {@code /macaloton ...}.
     */
    public static boolean isSlashCommandPrefix(String inputPrefix) {
        if (inputPrefix == null || !inputPrefix.startsWith("/")) {
            return false;
        }
        return isRootCommand(inputPrefix.substring(1));
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        String subcommand = args.hasAny() ? args.getString().toLowerCase(Locale.ROOT) : "help";
        switch (subcommand) {
            case "help":
                args.requireMax(0);
                logHelp(label);
                break;
            case "status":
                args.requireMax(0);
                logStatus();
                break;
            case "safety":
                args.requireMax(1);
                handleSafety(args);
                break;
            case "reload":
                args.requireMax(0);
                handleReload();
                break;
            case "gui":
                args.requireMax(0);
                if (this.macaloton instanceof Macaloton impl) {
                    impl.getMacalotonRuntime().openConfigScreen();
                } else {
                    logDirect("Macaloton GUI is unavailable on this IMacaloton instance.", ChatFormatting.RED);
                }
                break;
            case "shop":
                args.requireMax(2);
                handleShop(args);
                break;
            case "orders":
                args.requireMax(1);
                handleOrders(args);
                break;
            case "version":
                args.requireMax(0);
                logVersion();
                break;
            case "commands":
                args.requireMax(1);
                String helpTarget = args.hasAny() ? "help " + args.getString() : "help";
                this.macaloton.getCommandManager().execute(helpTarget);
                break;
            case "freecam":
                args.requireMax(1);
                String mode = args.hasAny() ? args.getString().toLowerCase(Locale.ROOT) : "toggle";
                if (this.macaloton instanceof Macaloton impl) {
                    boolean active = switch (mode) {
                        case "on" -> impl.getMacalotonRuntime().setFreecamEnabled(true);
                        case "off" -> impl.getMacalotonRuntime().setFreecamEnabled(false);
                        case "toggle" -> impl.getMacalotonRuntime().toggleFreecam();
                        default -> throw new CommandInvalidTypeException(args.consumed(), "on, off, or toggle");
                    };
                    logDirect("Freecam " + (active ? "enabled" : "disabled") + ".");
                }
                break;
            case "stop":
                args.requireMax(0);
                if (this.macaloton instanceof Macaloton impl) {
                    impl.getMacalotonRuntime().triggerKillSwitch();
                } else {
                    if (this.macaloton instanceof macaloton.Macaloton impl2 && impl2.getMaintenanceProcess() != null) {
                        impl2.getMaintenanceProcess().clearSavedResume();
                        impl2.getMaintenanceProcess().restoreDisplacedState();
                    }
                    this.macaloton.getPathingBehavior().cancelEverything();
                }
                logDirect("Macaloton stopped active processes and inputs.");
                break;
            default:
                throw new CommandInvalidTypeException(args.consumed(), "one of: " + String.join(", ", SUBCOMMANDS));
        }
    }

    private void logHelp(String label) {
        logDirect("Macaloton commands (#macaloton or /macaloton):");
        logSubcommandLine(label, "status", "Show pathing, safety, LLM router, and provider health");
        logSubcommandLine(label, "safety", "Show or toggle command guardrails & survival failsafes (on|off)");
        logSubcommandLine(label, "reload", "Reload config/macaloton/config.json and secrets.json");
        logSubcommandLine(label, "gui", "Open Macaloton configuration and status screen");
        logSubcommandLine(label, "freecam", "Toggle read-only client-side Freecam (on|off|toggle)");
        logSubcommandLine(label, "shop", "Inspect /shop status or run dryrun <item_id>");
        logSubcommandLine(label, "orders", "Inspect /orders status or trigger one-shot run");
        logSubcommandLine(label, "version", "Show Macaloton and Minecraft target version");
        logSubcommandLine(label, "commands", "List all Macaloton/Macaloton commands");
        logSubcommandLine(label, "stop", "Cancel active pathing and processes");
        logSubcommandLine(label, "help", "Show this Macaloton command overview");
    }

    private void logSubcommandLine(String label, String subcommand, String description) {
        MutableComponent line = Component.literal("  " + subcommand);
        line.setStyle(line.getStyle().withColor(ChatFormatting.WHITE));
        MutableComponent desc = Component.literal(" - " + description);
        desc.setStyle(desc.getStyle().withColor(ChatFormatting.DARK_GRAY));
        line.append(desc);
        line.setStyle(line.getStyle()
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to run " + label + " " + subcommand)))
                .withClickEvent(new ClickEvent.RunCommand(FORCE_COMMAND_PREFIX + label + " " + subcommand)));
        logDirect(line);
    }

    private void logStatus() {
        Optional<IMacalotonProcess> active = this.macaloton.getPathingControlManager().mostRecentInControl();
        Goal goal = this.macaloton.getPathingBehavior().getGoal();
        boolean pathing = this.macaloton.getPathingBehavior().isPathing();
        logDirect("Macaloton Status (MC 26.2 / Fabric):");
        logDirect("  Pathing: " + (pathing ? "active" : "idle"));
        logDirect("  Process: " + active.map(IMacalotonProcess::displayName).orElse("none"));
        logDirect("  Goal: " + (goal != null ? goal.toString() : "none"));

        if (this.macaloton instanceof Macaloton impl) {
            MacalotonRuntime runtime = impl.getMacalotonRuntime();
            MacalotonConfigManager cfgMgr = runtime.getConfigManager();
            MacalotonConfig cfg = cfgMgr.getConfig();
            LlmRouter router = runtime.getLlmRouter();

            for (String line : formatDiagnosticsStatusLines(runtime.getBuildInfo(), cfgMgr, HookCircuitBreaker.global())) {
                logDirect(line);
            }
            logDirect("  Whisper Router: " + (cfg.isWhisperRouterEnabled() ? "enabled" : "disabled")
                    + " | owners=" + cfg.getOwnerUsernames().size()
                    + " | gen=" + router.getCurrentGenerationId()
                    + " | failovers=" + router.getTotalFailovers()
                    + " | superseded=" + router.getSupersededCount());
            String activeProvider = router.getActiveProviderName();
            logDirect("  Active Provider: " + (activeProvider != null ? activeProvider : "none"));
            if (cfgMgr.getLastLoadError() != null) {
                logDirect("  Config Error: " + cfgMgr.getLastLoadError(), ChatFormatting.RED);
            }
            List<ProviderHealth.Snapshot> providers = router.getHealthSnapshots();
            if (providers.isEmpty()) {
                logDirect("  Providers: none enabled");
            } else {
                for (ProviderHealth.Snapshot snap : providers) {
                    String tag = snap.active() ? "*" : "-";
                    String errPart = snap.lastError() != null ? ", err=" + snap.lastError() : "";
                    logDirect(String.format("  %s %s [%s]: req=%d ok=%d fail=%d http=%d %dms%s",
                            tag, snap.name(), snap.model(), snap.requests(), snap.successes(),
                            snap.failures(), snap.lastHttpStatus(), snap.lastLatencyMs(), errPart));
                }
            }
            logSafetySummary(runtime);
        }
    }

    public static List<String> formatDiagnosticsStatusLines(
            BuildMetadata.Info buildInfo,
            MacalotonConfigManager cfgMgr,
            HookCircuitBreaker breaker
    ) {
        List<String> lines = new ArrayList<>();
        String version = buildInfo != null ? buildInfo.version() : BuildMetadata.FALLBACK_VERSION;
        String buildId = buildInfo != null ? buildInfo.buildId() : BuildMetadata.FALLBACK_BUILD_ID;
        lines.add("  Build: v" + version + " | buildId=" + buildId);

        MacalotonConfig cfg = cfgMgr != null ? cfgMgr.getConfig() : null;
        MacalotonConfigManager.LoadState loadState = cfgMgr != null
                ? cfgMgr.getConfigLoadState()
                : MacalotonConfigManager.LoadState.NOT_LOADED;
        String configSummary = switch (loadState) {
            case LOADED -> "loaded";
            case CREATED_DEFAULT -> "defaulted (created new config)";
            case MIGRATED -> "loaded (migrated in memory)";
            case DEFAULTED_ON_ERROR -> "defaulted (error fallback)";
            case NOT_LOADED -> "not loaded";
        };
        boolean automationOn = cfg != null && cfg.isAutomationEnabled();
        lines.add("  Config: " + configSummary + " (" + loadState.name() + ") | Automation: "
                + (automationOn ? "enabled" : "disabled"));

        if (breaker != null) {
            Map<String, Long> failures = breaker.getFailureCountsSnapshot();
            long totalFailures = 0L;
            for (Long count : failures.values()) {
                totalFailures += count;
            }
            List<String> disabled = breaker.getDisabledComponents();
            lines.add("  Hook Guard: totalFailures=" + totalFailures
                    + " | counters=" + failures
                    + " | disabled=" + (disabled.isEmpty() ? "none" : disabled));
        }
        return lines;
    }

    private void logSafetySummary(MacalotonRuntime runtime) {
        MacalotonConfig cfg = runtime.getConfigManager().getConfig();
        SafetyMonitor monitor = runtime.getSafetyMonitor();
        logDirect(String.format("  Safety: %s | minHP=%.1f | minFood=%d | voidOrLava=%s",
                cfg.isSafetyEnabled() ? "enabled" : "disabled",
                cfg.getMinHealthThreshold(),
                cfg.getMinFoodThreshold(),
                cfg.isEmergencyDisconnectOnVoidOrLava()));
        logDirect(String.format("  Guardrails: allowed=%d, blocked=%d | triggers: blocked=%d failsafe=%d",
                cfg.getAllowedCommandPrefixes().size(),
                cfg.getBlockedCommands().size(),
                monitor.getBlockedCommandsCount(),
                monitor.getFailsafeTriggersCount()));
        List<SafetyMonitor.TriggerRecord> recent = monitor.getRecentTriggers();
        if (!recent.isEmpty()) {
            logDirect("  Recent Safety Triggers:");
            int start = Math.max(0, recent.size() - 5);
            for (int i = start; i < recent.size(); i++) {
                SafetyMonitor.TriggerRecord rec = recent.get(i);
                logDirect("    [" + rec.category() + "] " + rec.timestamp() + " - " + rec.reason());
            }
        }
    }

    private void handleShop(IArgConsumer args) throws CommandException {
        if (!(this.macaloton instanceof Macaloton impl)) {
            logDirect("Macaloton shop navigator is unavailable on this IMacaloton instance.", ChatFormatting.RED);
            return;
        }
        MacalotonRuntime runtime = impl.getMacalotonRuntime();
        ShopNavigator nav = runtime.getShopNavigator();
        String action = args.hasAny() ? args.getString().toLowerCase(Locale.ROOT) : "status";
        if ("status".equals(action)) {
            MacalotonConfig cfg = runtime.getConfigManager().getConfig();
            logDirect("Macaloton Shop: effective=" + cfg.isShopEffective()
                    + " (automation=" + cfg.isAutomationEnabled() + ", shop.enabled=" + cfg.getShop().isEnabled() + ")"
                    + " | state=" + nav.getState()
                    + " | spend=" + nav.getSessionSpendTotal()
                    + "/" + nav.getCatalogConfig().getMaxSpendPerRun());
            return;
        }
        if ("dryrun".equals(action)) {
            String itemId = args.hasAny() ? args.getString() : "minecraft:golden_apple";
            String err = nav.requestPurchase(Minecraft.getInstance(), impl, runtime, itemId, true);
            if (err != null) {
                logDirect("Shop dry-run blocked: " + err, ChatFormatting.RED);
            } else {
                logDirect("Started /shop dry-run for " + itemId);
            }
            return;
        }
        throw new CommandInvalidTypeException(args.consumed(), "status or dryrun <item_id>");
    }

    private void handleOrders(IArgConsumer args) throws CommandException {
        if (!(this.macaloton instanceof Macaloton impl)) {
            logDirect("Macaloton orders navigator is unavailable on this IMacaloton instance.", ChatFormatting.RED);
            return;
        }
        MacalotonRuntime runtime = impl.getMacalotonRuntime();
        OrdersNavigator nav = runtime.getOrdersNavigator();
        String action = args.hasAny() ? args.getString().toLowerCase(Locale.ROOT) : "status";
        if ("status".equals(action)) {
            MacalotonConfig cfg = runtime.getConfigManager().getConfig();
            List<String> validTargets = OrdersDepositStateMachine.validateRuntimeTargetPlayers(cfg);
            MacalotonStateSnapshot snap = runtime.captureStateSnapshot();
            int pct = (int) Math.round(OrdersDepositStateMachine.computeFillRatio(snap.inventory()) * 100.0);
            logDirect("Macaloton Orders: effective=" + cfg.isOrdersEffective()
                    + " (automation=" + cfg.isAutomationEnabled() + ", orders.enabled=" + cfg.getOrders().isEnabled()
                    + ", autoTrigger=" + cfg.getOrders().isAutoTrigger() + ")"
                    + " | state=" + nav.getState()
                    + " | targets=" + (validTargets.isEmpty() ? "<global>" : String.join(",", validTargets))
                    + " | items=" + cfg.getOrders().getItems().size()
                    + " | inv=" + snap.inventory().occupiedSlots() + "/" + snap.inventory().totalSlots() + " (" + pct + "%)"
                    + " | threshold=" + (int) Math.round(cfg.getOrders().getFullnessThreshold() * 100.0) + "%"
                    + " | deposited=" + nav.getTotalStacksDepositedSession()
                    + " | lastRun=" + nav.getLastRunStatus());
            return;
        }
        if ("run".equals(action)) {
            String err = nav.requestDeposit(Minecraft.getInstance(), impl, runtime, false);
            if (err != null) {
                logDirect("Orders run blocked: " + err, ChatFormatting.RED);
            } else {
                logDirect("Started one-shot /orders deposit cycle");
            }
            return;
        }
        if ("dryrun".equals(action)) {
            String err = nav.requestDeposit(Minecraft.getInstance(), impl, runtime, true);
            if (err != null) {
                logDirect("Orders dry-run blocked: " + err, ChatFormatting.RED);
            } else {
                logDirect("Started /orders dry-run cycle");
            }
            return;
        }
        if ("enable".equals(action) || "disable".equals(action)) {
            boolean enable = "enable".equals(action);
            MacalotonConfig updated = runtime.getConfigManager().getConfig().copy();
            updated.getOrders().setEnabled(enable);
            if (enable && !updated.isAutomationEnabled()) {
                updated.setAutomationEnabled(true);
            }
            try {
                runtime.getConfigManager().saveConfig(updated);
                logDirect("Orders " + (enable ? "enabled" : "disabled")
                        + " (effective=" + updated.isOrdersEffective() + ")", ChatFormatting.GREEN);
            } catch (Exception e) {
                logDirect("Failed to save orders toggle: " + e.getMessage(), ChatFormatting.RED);
            }
            return;
        }
        if ("target".equals(action)) {
            String rawTarget = args.hasAny() ? args.getString() : "";
            String normalized = MacalotonConfigValidator.normalizeOrdersTargetBuyer(rawTarget);
            if (normalized.isBlank()) {
                MacalotonConfig updated = runtime.getConfigManager().getConfig().copy();
                updated.getOrders().setTargetPlayers(java.util.Collections.emptyList());
                try {
                    runtime.getConfigManager().saveConfig(updated);
                    logDirect("Orders target cleared (global /orders mode)", ChatFormatting.GREEN);
                } catch (Exception e) {
                    logDirect("Failed to save orders target: " + e.getMessage(), ChatFormatting.RED);
                }
                return;
            }
            try {
                List<String> targets = MacalotonConfigValidator.validateOrdersTargetPlayers(List.of(normalized));
                MacalotonConfig updated = runtime.getConfigManager().getConfig().copy();
                updated.getOrders().setTargetPlayers(targets);
                runtime.getConfigManager().saveConfig(updated);
                logDirect("Orders target set to " + targets.get(0) + " (/orders " + targets.get(0) + ")", ChatFormatting.GREEN);
            } catch (Exception e) {
                logDirect("Invalid orders target: " + e.getMessage(), ChatFormatting.RED);
            }
            return;
        }
        throw new CommandInvalidTypeException(args.consumed(), "status, run, dryrun, enable, disable, or target <player>");
    }

    private void handleSafety(IArgConsumer args) throws CommandException {
        if (!(this.macaloton instanceof Macaloton impl)) {
            logDirect("Macaloton runtime is unavailable on this IMacaloton instance.", ChatFormatting.RED);
            return;
        }
        MacalotonRuntime runtime = impl.getMacalotonRuntime();
        if (!args.hasAny()) {
            logSafetySummary(runtime);
            return;
        }
        String mode = args.getString().toLowerCase(Locale.ROOT);
        boolean enable;
        if ("on".equals(mode) || "enable".equals(mode) || "true".equals(mode)) {
            enable = true;
        } else if ("off".equals(mode) || "disable".equals(mode) || "false".equals(mode)) {
            enable = false;
        } else {
            throw new CommandInvalidTypeException(args.consumed(), "on or off");
        }
        String saveError = runtime.setSafetyEnabled(enable);
        if (saveError != null) {
            logDirect("Macaloton safety updated in memory (" + (enable ? "on" : "off") + "), but config save failed: " + saveError, ChatFormatting.YELLOW);
        } else {
            logDirect("Macaloton safety " + (enable ? "enabled" : "disabled") + " and saved.");
        }
    }

    private void handleReload() {
        if (!(this.macaloton instanceof Macaloton impl)) {
            logDirect("Macaloton runtime is unavailable on this IMacaloton instance.", ChatFormatting.RED);
            return;
        }
        MacalotonRuntime runtime = impl.getMacalotonRuntime();
        runtime.reloadConfig();
        MacalotonConfigManager cfgMgr = runtime.getConfigManager();
        if (cfgMgr.getLastLoadError() != null) {
            logDirect("Macaloton config reload failed: " + cfgMgr.getLastLoadError(), ChatFormatting.RED);
            return;
        }
        MacalotonConfig cfg = cfgMgr.getConfig();
        long enabledProviders = cfg.getProviders().stream().filter(p -> p != null && p.isEnabled()).count();
        logDirect(String.format("Macaloton config reloaded (%d enabled providers, %d owners, gen=%d).",
                enabledProviders, cfg.getOwnerUsernames().size(), runtime.getLlmRouter().getCurrentGenerationId()));
    }

    private void logVersion() {
        BuildMetadata.Info info = (this.macaloton instanceof Macaloton impl)
                ? impl.getMacalotonRuntime().getBuildInfo()
                : BuildMetadata.resolve();
        logDirect("Macaloton v" + info.version() + " [buildId=" + info.buildId() + "] (MC 26.2, based on Baritone LGPL-3.0)");
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return new TabCompleteHelper(SUBCOMMANDS)
                    .filterPrefix(args.getString())
                    .stream();
        }
        if (args.hasExactly(2) && "safety".equalsIgnoreCase(args.getString())) {
            return new TabCompleteHelper(new String[]{"on", "off"})
                    .filterPrefix(args.getString())
                    .stream();
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Macaloton agent controls (#macaloton / /macaloton)";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "Root command namespace for Macaloton agent controls.",
                "Can be invoked using either #macaloton or /macaloton.",
                "",
                "Usage:",
                "> macaloton [help] - Show Macaloton command overview",
                "> macaloton status - Show pathing, safety, LLM router, and provider health",
                "> macaloton safety [on|off] - Show or toggle command guardrails & survival failsafes",
                "> macaloton reload - Reload config/macaloton/config.json and secrets.json",
                "> macaloton gui - Open Macaloton configuration and status screen",
                "> macaloton version - Show Macaloton version info",
                "> macaloton commands [cmd] - List Macaloton/Macaloton commands",
                "> macaloton stop - Cancel active pathing and processes"
        );
    }
}
