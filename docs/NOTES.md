# Macaloton Engineering Notes

## SurvivalFailsafe Health and Hunger Triggers (Future Demotion)
- **Current behavior (unchanged in Gate A2):** When `automationEnabled` is `true`, `safetyEnabled` is `true`, and the bot has an active task, `SurvivalFailsafe` ([SurvivalFailsafe.java](../baritone/src/main/java/macaloton/safety/SurvivalFailsafe.java)) triggers an emergency disconnect if health drops to or below `minHealthThreshold` (`6.0`), food level drops to or below `minFoodThreshold` (`4`), or `emergencyDisconnectOnVoidOrLava` triggers in lava or void.
- **Planned future change:** Once the Survival and Maintenance handlers (auto-hunger eating and totem/combative survival recovery in Milestones M7–M8) are implemented, `SurvivalFailsafe`'s health and hunger disconnect triggers should be demoted to a last resort (only after maintenance/recovery handlers fail or are unavailable), rather than immediately disconnecting on moderate damage or low food.
- For now (during Prerequisite Gates A1–A4), do not alter `SurvivalFailsafe`'s trigger thresholds or disconnect behavior.
