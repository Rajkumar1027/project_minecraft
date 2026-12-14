# Macaloton

> Based on [Baritone](https://github.com/cabaletta/baritone) (LGPL-3.0).

**Macaloton** is an autonomous Minecraft `26.2` Fabric agent built cleanly on top of Baritone's A* pathfinding engine, adding multi-provider LLM whisper routing, command/survival safety guardrails, a viewport-responsive configuration GUI & 2D HUD badge, and upcoming autonomous maintenance/shop/orders workflows.

## Quick Start

1. Build Macaloton from `baritone/` with **JDK 25**:
   ```powershell
   .\gradlew.bat cleanTest build --no-daemon --console=plain
   ```
2. Copy `baritone/dist/macaloton-standalone-fabric-0.1.0+mc26.2.jar` into `%APPDATA%\.minecraft\mods\` alongside **Fabric Loader >=0.19.3** and **Fabric API (`0.161.2+26.2`)**.
3. Launch Minecraft `26.2` and try:
   - `#help` — list all core pathing and task commands
   - `#goto ~30 ~ ~30` / `#mine oak_log 8` / `#stop`
   - `#macaloton gui` (or press `M`) — open `MacalotonScreen` to manage Owners, AI toggles, API secrets (`config/macaloton/secrets.json`), and Orders
   - `#macaloton status` — inspect build ID, config load status, and hook health

## Documentation

- [Features](FEATURES.md)
- [Installation & setup](SETUP.md)
- [Usage (chat control)](USAGE.md)
- [Settings reference](src/api/java/macaloton/api/Settings.java)

## API

Usage of anything located outside of the `macaloton.api` package is not supported by the API release JAR (`macaloton-api-fabric-*.jar`).

Basic example for changing settings and pathing to an X/Z goal:

```java
MacalotonAPI.getSettings().allowSprint.value = true;
MacalotonAPI.getSettings().primaryTimeoutMS.value = 2000L;
MacalotonAPI.getProvider().getPrimaryMacaloton().getCustomGoalProcess().setGoalAndPath(new GoalXZ(10000, 20000));
```

## License & Upstream Attribution

Macaloton is licensed under **LGPL-3.0** (see [LICENSE](LICENSE)) and is based on [cabaletta/baritone](https://github.com/cabaletta/baritone) (`26.2` branch).

### Additional Special Thanks To

![YourKit-Logo](https://www.yourkit.com/images/yklogo.png)

YourKit supports open source projects with innovative and intelligent tools for monitoring and profiling Java and .NET applications.
YourKit is the creator of the [YourKit Java Profiler](https://www.yourkit.com/java/profiler/), [YourKit .NET Profiler](https://www.yourkit.com/.net/profiler/), and [YourKit YouMonitor](https://www.yourkit.com/youmonitor/).
We thank them for granting upstream Baritone an OSS license.
