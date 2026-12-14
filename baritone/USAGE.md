(assuming you already have Macaloton [set up](SETUP.md))

# Prefix

Macaloton's chat control prefix is `#` by default.

Macaloton commands can also by default be typed in the chatbox (`chatControl`), or triggered via `#` (`prefixControl`) or `/macaloton`. However if you make a typo without `#`, it goes into public chat, so using `#` is suggested.

To disable direct chat control (with no prefix), turn off the `chatControl` setting. To disable chat control with the `#` prefix, turn off the `prefixControl` setting. Be careful not to leave all control methods disabled (if you do, reset your settings by deleting `minecraft/config/macaloton/macaloton-settings.txt` and relaunching).

# Getting Help In-Game

Try `#help` — commands are clickable and support tab completion!

- `#help sel` for selection commands
- `#help wp` for waypoints
- `#macaloton gui` (or keybind `M`) to open the Macaloton configuration screen
- `#macaloton status` to inspect build ID, config state, hook health, and safety status
- `#macaloton stop` (or owner whisper `macaloton stop`) for the always-on kill switch

# Commands

**All** of these commands take the `#` prefix (or `/macaloton` for Macaloton-specific subcommands):

- `help` to list all commands
- `macaloton gui` to open `MacalotonScreen` (Owners, General & AI, Secrets, Orders)
- `macaloton status` to show runtime build ID, config state, and safety counters
- `macaloton reload` to reload `config/macaloton/config.json` and `secrets.json`
- `macaloton safety <on|off>` to toggle command/survival guardrails
- `macaloton stop` to immediately halt all processes and clear inputs

To toggle a boolean setting, run `#<settingName>` (for example `#allowBreak`). For a numeric setting, pass the new value (like `#primaryTimeoutMS 250`). It is case-insensitive. To reset a setting to its default value, run `#<settingName> reset`. To reset all settings, run `#reset`. To see all modified settings, run `#modified`.

Core pathing and task commands:

- `thisway 1000` then `path` to go in the direction you're facing for a thousand blocks
- `goal x y z` or `goal x z` or `goal y`, then `path` to set a goal to a certain coordinate then path to it
- `goto x y z` or `goto x z` or `goto y` to go to a certain coordinate (starts immediately)
- `goal` to set the goal to your player's feet (`goal clear` to clear)
- `cancel` or `stop` to stop everything (`forcecancel` is also available)
- `goto portal` or `goto ender_chest` or `goto <block_type>` to go to a block
- `mine diamond_ore iron_ore` to mine diamond ore or iron ore (`mine 64 diamond_ore` to limit count)
- `click` to click your destination on the screen
- `wp` for waypoints (`#wp save user home`, `#wp goal home`, `#wp goal death`)
- `build <file>` to build a schematic from `schematics/`
- `tunnel` to dig a 1x2 tunnel (or `tunnel <height> <width> <depth>`)
- `farm` to automatically harvest, replant, or bone meal crops
- `axis` to go to an axis or diagonal axis at y=120
- `explore x z` to explore loaded/unseen chunks from `(x, z)`
- `invert` to invert the current goal and path away from it
- `come` tells Macaloton to head towards your camera
- `blacklist` stops Macaloton from targeting the closest block
- `eta` to view estimated time until the next segment and goal
- `proc` to inspect the active process
- `repack` to re-cache chunks around you
- `reloadall` / `saveall` to reload or save Macaloton's world cache
- `find` to search Macaloton's cache for a block
- `surface` or `top` to head towards the closest surface-like area
- `version` to get the version of Macaloton you're running

All settings and their documentation are defined in [Settings.java](src/api/java/macaloton/api/Settings.java).

Important settings you may want to inspect:

- `smoothLook` / `smoothLookTicks` / `freeLook` (defaults: `true`, `10`, `false`)
- `allowBreak`, `allowSprint`, `allowPlace`, `allowParkour`, `allowParkourPlace`
- `allowSwimming`, `blockPlacementPenalty`, `renderCachedChunks`
- `legitMine`, `backfill`, `acceptableThrowawayItems`, `blocksToAvoidBreaking`
- `mineScanDroppedItems`, `allowDiagonalAscend`

# Troubleshooting / common issues

## Why doesn't Macaloton respond to my chat commands?

1. Confirm the JAR is installed in `mods/` and created `config/macaloton/` in your Minecraft directory.
2. Confirm you are using `#` (for example `#help`) or `/macaloton status`.
3. If direct chat control (`chatControl`) is disabled, `#` still works unless `prefixControl` is disabled in `config/macaloton/macaloton-settings.txt`.
