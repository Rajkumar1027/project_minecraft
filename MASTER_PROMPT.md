# Project Macaloton — Master Engineering Prompt

## 1. Project Overview & Ground Rules
- **Goal:** Fork and evolve `cabaletta/baritone` (`26.2` branch) into **Macaloton**, a Fabric 26.2 autonomous Minecraft agent with multi-provider LLM whisper routing, safety/anti-staff guardrails, a custom status/config GUI, water/schematic agent overrides, and local/cloud RL telemetry.
- **Workspace Layout:** Root is `C:\project_minecraft\`, and the Baritone source tree lives in `C:\project_minecraft\baritone\`.
- **Clean-Room Rule:** Modify the clean `baritone/` source tree directly. Ignore `baritone-standalone-fabric-1.19.0.jar` and `baritone_reverse_engineering_report.md`; do not use them as code sources.
- **License Preservation:** Keep Baritone's `LICENSE` (LGPL-3.0) and existing file copyright headers intact.
- **Build System & Toolchain:**
  - Target Minecraft `26.2` (Fabric Loader `>=0.19.3`) with **JDK 25** (`C:\Program Files\Eclipse Adoptium\`).
  - **Keep Unimined**—do not migrate to Fabric Loom and do not add a toolchain download plugin.
  - MC 26.2 screen API: `Minecraft.getInstance().gui.setScreen(...)`.
- **Secrets & Git Hygiene:** Never commit API keys or secrets. Keep `config/macaloton/secrets.json`, `.gradle/`, `build/`, `dist/`, `bin/`, and `*.jar` in `.gitignore`.
- **Execution Protocol:** Execute **strictly one phase per instruction**. After each phase, run `.\gradlew.bat build` inside `baritone/`, verify zero compilation errors, summarize changed files, and **stop** for review before starting the next phase.

---

## 2. Phase Roadmap

### Phase 0 — Environment & Baseline Build
1. In `baritone/gradle.properties`, set `available_loaders=fabric` so only the Fabric subproject builds, and commit this change separately with message `"build: trim to fabric"`.
2. Run `.\gradlew.bat build` inside `baritone/` using the installed JDK 25.
3. Verify that the `api` and `standalone` JARs and `checksums.txt` are produced inside `baritone/dist/`.
4. Stop and report the exact output artifacts.

### Phase 1 — Core Rebrand & Command Infrastructure
1. Rebrand mod metadata (`fabric.mod.json` mod ID `macaloton`, display name `Macaloton`, description, and version metadata) while preserving LGPL-3.0 attribution.
2. Ensure all core Baritone commands (`#help`, `#goto`, `#mine`, `#click`, `#stop`, `#elytra`, `#build`, etc.) compile and work identically on MC 26.2, and add a `/macaloton` / `#macaloton` root command namespace for Macaloton-specific controls.
3. Verify `.\gradlew.bat build` produces updated `macaloton` Fabric JARs in `baritone/dist/`.

### Phase 2 — Multi-Model LLM Whisper Router (`LlmRouter`)
1. Create `config/macaloton/config.json` (default non-secret settings + ordered provider list) and `config/macaloton/secrets.json` (gitignored API keys, with environment variable fallback).
2. Implement an async OpenAI-compatible `/v1/chat/completions` `LlmRouter` using `java.net.http.HttpClient` that iterates through the configured `providers` array in priority order and automatically fails over to the next provider on HTTP `429`, `402`, `5xx`, or timeout.
3. Listen for incoming whispers (`/w` / `/msg`) from configured `ownerUsernames` only; ignore all other players.
4. Enforce a monotonic `generationId` guard so superseded async responses are discarded, validate strict JSON output (`{"commands": ["..."], "reply": "..."}`), execute Baritone/Macaloton commands safely on the Minecraft client thread, and whisper back concise status replies.

### Phase 3 — Safety Guardrails & Staff Auto-Logout
1. Add configurable command allowlists/denylists so LLM responses cannot execute destructive or unauthorized commands.
2. Add survival failsafes (critical health/hunger/void/lava triggers) and an anti-staff watchdog that immediately disconnects from the server when configured staff usernames or staff alert patterns appear in chat or the player list.

### Phase 4 — Custom In-Game Status & Config GUI
1. Implement a custom `Screen` opened via `Minecraft.getInstance().gui.setScreen(...)` and bound to a configurable keybind / `#macaloton gui`.
2. Display real-time provider health (active provider, failover count, last HTTP status/latency), per-provider request counters, active owner/safety toggles, and RL telemetry toggles.

### Phase 5 — Autonomous Agent Overrides (Water & Schematics)
1. Add recovery hooks for water/swimming pathing stalls and Litematica/schematic placement stalls (stuck detection, retry/reposition, and optional LLM escalation when heuristics fail).

### Phase 6 — Reinforcement Learning Telemetry & Optional MongoDB Sync
1. Record structured task episodes and state-action-reward transitions locally to NDJSON files in `config/macaloton/telemetry/`.
2. If `mongoUri` is set in `config/macaloton/secrets.json`, asynchronously batch-sync completed episodes to MongoDB Atlas; if unset or offline, continue logging locally without errors.
