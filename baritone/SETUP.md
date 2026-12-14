# Installation

The easiest way to install **Macaloton** is as a **Fabric 26.2** mod (with Fabric Loader `>=0.19.3` and Fabric API).

Once Macaloton is installed, look [here](USAGE.md) for instructions on how to use it.

## Artifacts

Building Macaloton will create the final artifacts in the `dist/` directory alongside `checksums.txt`.

**The Fabric releases can simply be added to your Minecraft `mods/` folder:**

- If another mod integrates with Macaloton's API, use `macaloton-api-fabric-<VERSION>.jar`.
- If you are diagnosing a bug or stack trace, use `macaloton-unoptimized-fabric-<VERSION>.jar`.
- For standard play, use `macaloton-standalone-fabric-<VERSION>.jar`.

Here's what the various qualifiers mean:

- **API**: Only non-API (`macaloton.api.*`) classes are obfuscated. Used when other mods integrate with Macaloton.
- **Standalone**: Internal classes are shrunk/obfuscated by ProGuard while keeping config, GUI, router, safety, and diagnostic names readable.
- **Unoptimized**: Nothing is obfuscated by ProGuard. Useful for debugging and crash reports.

If you build from source, you will also find ProGuard mapping files in `mapping/` (`mappings-fabric-standalone.txt`).

## Build it yourself

### Requirements
- **Minecraft:** `26.2` (Fabric Loader `>=0.19.3`)
- **Java:** **JDK 25** (for example, Eclipse Temurin 25 from <https://adoptium.net/>)

To verify your Java version, run `java -version` in a command prompt or terminal.

### Command Line

On Windows:
```powershell
.\gradlew.bat cleanTest build --no-daemon --console=plain
```

On macOS and Linux:
```bash
./gradlew cleanTest build --no-daemon --console=plain
```

Note: `gradle.properties` sets `available_loaders=fabric` so only the Fabric subproject builds by default.

## IntelliJ / VS Code

- Open `baritone/` as a Gradle project using JDK 25.
- Refresh the Gradle project to resolve Unimined, Fabric Loader, and Fabric API dependencies.
