# Macaloton

> Autonomous Minecraft `26.2` (Fabric) pathing, mining, and server-automation agent (`0.1.0+mc26.2`), based on [Baritone](https://github.com/cabaletta/baritone) (LGPL-3.0).

---

## 1. Project Overview

**Macaloton** extends Baritone's A* pathfinding engine for **Minecraft 26.2 (Fabric)** with:

- **In-Game Configuration Screen (`MacalotonScreen`)** — 4-tab viewport-responsive UI (`General & AI`, `Owners`, `Secrets`, `Orders`) with inline validation and atomic persistence.
- **Visual Searchable Item Picker (`MacalotonItemPickerScreen`)** — `9x6` (`54` items/page) grid over `BuiltInRegistries.ITEM`, live filtering by display name or registry ID, hover tooltips, **`Held`** main-hand shortcut, and one-click **`+ <Owner>`** target buttons.
- **2D HUD Corner Badge (`MacalotonHudOverlay`)** — live bot state (`IDLE`, `MINING`, `DELIVERING`, `BUILDING`, `SURVIVAL`, `RECOVERY`, `MAINTENANCE`, `ORDERS`, `BREATH`), RL mode, and token counter/budget.
- **Owner-Allowlisted Whisper Control & Emergency Kill Switch** — processes whispers strictly from `ownerUsernames` (including custom server `(From <Owner>) <command>` format) with an unconditional `macaloton stop` kill switch.
- **Multi-Provider LLM Whisper Router (`LlmRouter`)** — async OpenAI-compatible `/v1/chat/completions` failover across configured providers with `generationId` stale-response protection and command allowlist/blocklist guardrails.
- **Proactive Swimming & Underwater Breath Recovery (`BreathRecoveryProcess`)** — fixes grounded/current swim stalls on MC 26.2 and surfaces to recover air before resuming paused underwater tasks.
- **Structured State Providers & Bounded Drop Collection (`MacalotonStateProvider`, `DropVerificationProcess`)** — deterministic vitals/inventory/durability/Mending/totem snapshots and timeout-bounded `ItemEntity` drop pickup.
- **Spend-Capped `/shop` GUI Engine (`ShopNavigator`)** — dry-run verification, slot/title matching, lore price cap enforcement, and safety/kill-switch interrupts.
- **Allowlist-Gated `/orders` Auto-Deposit Engine (`OrdersNavigator`, `OrdersDepositProcess`)** — fullness-triggered auto-deposit strictly to allowlisted owner targets with `QUICK_MOVE` transfers and timeout/safety aborts.

---

## 2. Requirements & Installation

### Runtime Requirements
- **Minecraft:** `26.2`
- **Fabric Loader:** `>= 0.19.3`
- **Fabric API:** `0.161.2+26.2`

### Install Steps (Windows)
1. Install **Fabric Loader (`>= 0.19.3`)** for Minecraft `26.2` and place **Fabric API (`0.161.2+26.2`)** in `%APPDATA%\.minecraft\mods\`.
2. Copy the standalone mod JAR from `dist/` into your mods folder:
   ```powershell
   Copy-Item "C:\project_minecraft\baritone\dist\macaloton-standalone-fabric-0.1.0+mc26.2.jar" "$env:APPDATA\.minecraft\mods\" -Force
   ```
3. Launch your Fabric `26.2` profile.

---

## 3. Configuration & Security (`config/macaloton/`)

Macaloton isolates non-secret settings from API keys and keeps all autonomous systems **disabled by default**:

- `automationEnabled`: `false`
- `shop.enabled`: `false`
- `orders.enabled`: `false`

| File | Purpose |
|---|---|
| `config/macaloton/config.json` | Non-secret settings: `automationEnabled`, `whisperRouterEnabled`, `ownerUsernames` allowlist, `shop.enabled`, `orders` (`enabled`, `targetPlayers`, `items`, `fullnessThreshold`), `hudEnabled`, `rlMode`, `tokenBudget`, `providers`, and command guardrails. |
| `config/macaloton/secrets.json` | **LLM provider API keys only** (gitignored). Masked in `MacalotonScreen` (`*` formatter, copy/cut disabled), **never** written to `config.json`, **never** logged, and **never** displayed on the HUD. |
| `config/macaloton/shop.json` | `/shop` menu click paths, item allowlist, `maxSpendPerRun`, `maxPurchasesPerItemPerRun`, `dryRun` flag, click cooldowns, and hostile-mob safety radius. |

---

## 4. In-Game GUI, Keybinds & 2D HUD

- **Open Configuration Screen:** Press **`M`** (configurable under `key.macaloton.open_gui` in Minecraft Controls) or run `#macaloton gui` / `/macaloton gui`.
- **`MacalotonScreen` Tabs:**
  - **General & AI:** Toggle `Automation`, `Whisper Router`, `Shop`, `Orders`, `HUD Badge`, `RL Mode`, edit `Token Budget`, and inspect live `Bot State`, `Tokens Used`, `Shop Spend`, and active LLM provider status.
  - **Owners:** Add/remove allowlisted Minecraft usernames (`ownerUsernames`).
  - **Secrets:** Enter or clear masked LLM provider API keys saved exclusively to `secrets.json`.
  - **Orders:** Toggle `Orders Enabled`, configure `Fullness`, edit `Items (IDs)` (or click **`Search Items...`** to open `MacalotonItemPickerScreen` / **`Held`** to insert your main-hand item), and add/remove allowlisted `Target Player` entries (with one-click **`+ <Owner>`** buttons).
- **2D HUD Badge:** Compact top-left overlay displaying current `MacalotonBotState`, `RL` mode, and `TOK:<used>/<budget>` (toggleable via `hudEnabled`).

---

## 5. Commands & Owner Whisper Control

### Macaloton Commands (`#macaloton` or `/macaloton`)
- `#macaloton gui` — open `MacalotonScreen`
- `#macaloton status` — show build ID, config load status, hook failure counters, LLM provider health, and safety state
- `#macaloton reload` — reload `config.json`, `secrets.json`, and `shop.json`
- `#macaloton safety <on|off>` — toggle command/survival safety guardrails
- `#macaloton shop status` / `#macaloton shop dryrun <item_id>` — inspect `/shop` status or verify a `/shop` menu path without buying
- `#macaloton orders status` / `#macaloton orders run` — inspect `/orders` status or trigger a one-shot deposit cycle when enabled
- `#macaloton stop` — emergency kill switch (cancels active processes, clears inputs, closes open containers)

### Owner Whispers & Kill Switch
- Incoming whispers (`/w`, `/msg`, and custom server `(From <Owner>) <command>` format) are accepted **only** from usernames in `ownerUsernames`.
- Whispering **`macaloton stop`** (e.g. `/w <BotName> macaloton stop`) triggers the unconditional emergency kill switch at any time, even when `automationEnabled` is `false`.

### Core Pathing & Mining Commands
- `#help` — interactive command list
- `#goto <x> <y> <z>` / `#goto <x> <z>` / `#goto <block>`
- `#mine <block>` / `#mine <count> <block>` (e.g. `#mine 8 oak_log`)
- `#set legitMine true` / `#set smoothLook true` / `#stop`

---

## 6. Building from Source & Artifacts

### Build Requirements
- **JDK 25** (Eclipse Adoptium Temurin 25 at `C:\Program Files\Eclipse Adoptium\`)
- **Unimined** + Gradle wrapper (`available_loaders=fabric`)

### Build & Verify
```powershell
.\gradlew.bat cleanTest build --no-daemon --console=plain
```

Output artifacts in `dist/`:
- `macaloton-standalone-fabric-0.1.0+mc26.2.jar` — standard ProGuard-optimized Fabric mod JAR for gameplay
- `macaloton-unoptimized-fabric-0.1.0+mc26.2.jar` — unobfuscated JAR for debugging/stack traces
- `macaloton-api-fabric-0.1.0+mc26.2.jar` — API-preserving JAR for mod integrations
- `checksums.txt` — SHA-1 hashes and build timestamps

## Documentation & API

- [Features](FEATURES.md)
- [Installation & setup](SETUP.md)
- [Usage (chat control)](USAGE.md)
- [Settings reference](src/api/java/macaloton/api/Settings.java)

```java
MacalotonAPI.getSettings().allowSprint.value = true;
MacalotonAPI.getSettings().primaryTimeoutMS.value = 2000L;
MacalotonAPI.getProvider().getPrimaryMacaloton().getCustomGoalProcess().setGoalAndPath(new GoalXZ(10000, 20000));
```

---

## 7. License & Attribution

Macaloton is licensed under **LGPL-3.0** (see [LICENSE](LICENSE)) and is based on [cabaletta/baritone](https://github.com/cabaletta/baritone) (`26.2` branch).

### Additional Special Thanks To

![YourKit-Logo](https://www.yourkit.com/images/yklogo.png)

YourKit supports open source projects with innovative and intelligent tools for monitoring and profiling Java and .NET applications.
YourKit is the creator of the [YourKit Java Profiler](https://www.yourkit.com/java/profiler/), [YourKit .NET Profiler](https://www.yourkit.com/.net/profiler/), and [YourKit YouMonitor](https://www.yourkit.com/youmonitor/).
We thank them for granting upstream Baritone an OSS license.
