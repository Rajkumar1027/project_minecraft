# Baritone (Fabric, "1.19.0" build) — Full Reverse-Engineering Report

Artifact: `baritone-standalone-fabric-1.19.0.jar`
Size: 4,742,803 bytes
SHA-256: `b0641910b5829a2864c4d3ded38b34ece4e9e7fef0ed8edcc0a44094e45ba883`
Method: REA (`open_binary` → `inspect_artifact` → `extract_artifact`), CFR 0.152 decompilation, direct source review.
All citations are `Class.java:LINE` in the CFR output of this exact JAR. Class names are **obfuscated**; upstream-role names in brackets are structural inference, not Mojang/Yarn mappings.

---

## 0. Integrity and provenance notes

- ZIP container: 1337 entries, 445 regular files; 441 `.class`, 2 `.json`, 1 nested jar (`nether-pathfinder-1.6.jar`), 1 `MANIFEST.MF`.
- Decompiled tree is flat (`baritone/`), 290 `.java` at top level, 319 total. No `pathing/`, `process/`, `cache/` subpackages survive the trimming.
- Two classes (`lg`, `fb`) had no source in the first CFR pass and were recovered separately with the JAR on `--extraclasspath`.
- **Version anomaly (confirmed):** filename claims 1.19.0; `fabric.mod.json` declares Minecraft `26.2`, loader `>=0.19.3`, and `"entrypoints": {}`. Code uses `net.minecraft.resources.Identifier`, `RenderPipelines`, `StagedVertexBuffer`, `CameraRenderState`, `GpuBufferSlice`, `Input`, `DataComponents`, `ItemEnchantments`, `ClientChunkCache$Storage` — i.e. a 1.21.5+/1.21.9-era API surface. This is a repacked/reobfuscated modified build, not stock Baritone 1.19.
- Trimmed "standalone" API: `baritone.api` keeps only `IBaritoneProvider`, `BlockOptionalMeta` (+ inner `$a`), `MyChunkPos`; commands keep only `FollowCommand`.

### Recovered identifier map (selected)

| Obf | Role (inferred) | Evidence |
|---|---|---|
| `c` | Baritone bootstrap/settings holder | `c.java:25-35` |
| `a` | `IBaritone` implementation + static executor | `a.java:57`, `a.java:83-110` |
| `d` | `IBaritone` interface | method set `fc,ez,kb,kf,jm,jv,jx,jt,kc,cr,fo,lf,lc,ly,hn,ks,hm` |
| `co`/`kv` | `IBaritoneProcess` / abstract process base | `co.java:11-32`, `kv.java` |
| `lf` | `PathingControlManager` | `lf.java:35-144` |
| `fc` | `PathingBehavior` | `lg.java`, `lf.java:117-144` |
| `jf` | `PathExecutor` (`cn` = `IPathExecutor`) | `jf.java` |
| `ho`/`hp`/`hr`/`hs` | A* search / abstract search / node / binary heap | `ho.java:38-45`, `hp.java`, `hr.java:23-32`, `hs.java` |
| `by`+`bz..cj` | `Goal` + 11 goal impls | `by.java` |
| `hu`+`iv..jc` | `Movement` base + 13 movement impls | `hu.java:59`, `iv.java:49-127` |
| `hv` | `MovementHelper` (canWalkThrough/canBreak) | `hv.java:147-200` |
| `ck` | physics cost constants | `ck.java` (4097-entry table) |
| `fl` (`p`) | world scanner singleton | `fl.java`, default `chunkRange = 10` |
| `bd`/`hm`/`t`/`r`/`af` | command manager / commands / args | `bd.java`, `hm.java` |
| `e`/`em` | settings registry / `settings.txt` persistence | `e.java` (452 l.), `em.java` (281 l.) |
| `bk`/`bs`/`bp`/`br` | GameEvent / its enum / TickEvent / cancelable chat event | `bk.java:8-14`, `bs.java:9-26`, `bp.java:12-53`, `br.java:6-8` |
| `lg` | `GameEventListener` impl registered on `lf` | `lg.java` |
| `fp` | event-listener lambda object | `BaritoneProvider.java:22-53` |

---

## 1. Entry point, Fabric integration, game hijacking

### 1.1 Static bootstrap
```java
// c.java:25-35
static {
    a = new e();                       // settings registry
    em.a(a, "settings.txt");           // load persisted settings
    a = (IBaritoneProvider)Class.forName("baritone.BaritoneProvider").newInstance();
}
```
No Fabric entrypoints are declared (`fabric.mod.json` `"entrypoints": {}`), so Baritone is instantiated lazily through its own static holder and a `Mixin`-driven path, not by `ModInitializer`.

### 1.2 Provider / per-player instance
`BaritoneProvider.java:22-53`:
- `CopyOnWriteArrayList<d> a` — all `IBaritone` instances.
- ctor registers a global event listener: `((a)this.b(Minecraft.getInstance())).a(fp::new)`.
- `b(Minecraft)` lazily creates one `a` (obfuscated `IBaritone` impl) per `Minecraft` and caches it.
- `a()` returns the singleton provider `fl.a`.

### 1.3 The 21 mixins (`mixins.baritone.json`, package `baritone.launch.mixins`, `compatibilityLevel: JAVA_17`, `defaultRequire: 1`, `injectors.maxShiftBy: 2`, all `"client"`)

| Mixin | Target | Injection (exact) |
|---|---|---|
| `MixinMinecraft` | `Minecraft` | `<init>` RETURN; `tick` BEFORE write of `gui` field (opcode 180, slice from `missTime` read opcode 181) → pre-tick event; `tick` RETURN → post-tick; `tick` AFTER `ClientLevel.tickEntities()` → `bk(bs.b)`; `setLevel` HEAD+RETURN; `tick` redirects `Gui.screen()` inside the same slice |
| `MixinClientPlayerEntity` | `LocalPlayer` | `tick` AFTER `AbstractClientPlayer.tick()` → `bk(bs.a)`; `aiStep` redirects `Abilities.mayfly`, `LocalPlayer.mayFly()`, `Input.sprint()`, `LocalPlayer.tryToStartFallFlying()`; `rideTick` HEAD |
| `MixinClientPlayNetHandler` | `ClientPacketListener` | `sendChat(String)` HEAD cancellable (command capture); `handleLevelChunkWithLight` RETURN; `handleForgetLevelChunk` HEAD+RETURN; `handleBlockUpdate` RETURN; `handleChunkBlocksUpdate` RETURN; `handlePlayerCombatKill` before `shouldShowDeathScreen()` |
| `MixinClientChunkProvider` | `ClientChunkCache` | shadowed cache fields; overrides chunk load/unload for cache capture |
| `MixinChunkArray` | `ClientChunkCache$Storage` | 9 `@Shadow` fields (chunk-array internals) |
| `MixinEntity` | `Entity` | `moveRelative` HEAD + RETURN (input rewrite) |
| `MixinLivingEntity` | `LivingEntity` | `jumpFromGround` HEAD + redirect `getYRot()`; `updateFallFlyingMovement` before `getLookAngle()`; `travelFallFlying` AFTER `move(...)` |
| `MixinNetworkManager` | `Connection` | `sendPacket` HEAD+RETURN; `channelRead0` before `genericsFtw(...)` + RETURN |
| `MixinPlayerController` | `MultiPlayerGameMode` | `@Accessor isDestroying` (get+set), `destroyBlockPos`, `destroyDelay`; `@Invoker ensureHasSentCarriedItem` |
| `MixinItemStack` | `ItemStack` | `setDamageValue` TAIL |
| `MixinLootTable` / `MixinLootContextBuilder` | `LootTable` / builder | `@Invoker`; `create` redirects `reloadableRegistries()` |
| `MixinPalettedContainer` / `MixinPalettedContainer$Data` | chunk palette | 2× `@Unique`; 2× `@Accessor` |
| `MixinWorldRenderer` | `LevelRenderer` | `render` RETURN (path render hook) |
| `MixinRenderType` / `MixinRenderPipelines` | render types | `@Shadow` fields (custom path rendering) |
| `MixinScreen` | `Screen` | `defaultHandleGameClickEvent` HEAD cancellable (clickable chat) |
| `MixinCommandSuggestionHelper` | tab-complete helper | `updateCommandInfo` HEAD cancellable (Baritone command completion) |
| `MixinEntityRenderManager` | `EntityRenderDispatcher` | class mixin (fallback debug rendering) |
| `MixinFireworkRocketEntity` | `FireworkRocketEntity` | 3 `@Shadow` fields (elytra boost pathing) |

### 1.4 Tick/lifecycle wiring
- `MixinMinecraft.java:57-64` dispatches the pre-tick `bp` with phase `bp.a.a`; `:66-76` post-tick at RETURN; `:78-84` dispatches `bk(bs.b)` after `tickEntities()`; `:86-98` re-dispatches on `setLevel`.
- `MixinClientPlayerEntity.java:59-65` dispatches `bk(bs.a)` right after the player tick.
- Event classes: `bk` = single-field event (`bk.java:8-14`), `bs` = two-value enum (`bs.java:9-26`), `bp` = tick event carrying `bs` type + phase enum + monotonic id (`bp.java:12-53`), `br` = cancelable base with `public boolean a` (`br.java:6-8`).
- `MixinClientPlayNetHandler.java:63` intercepts `sendChat` at HEAD, cancellable, wraps the string into a `bg` (extends `br`), obtains Baritone via `c.a().a(minecraft.player)` — this is the chat-command entry.

---

## 2. Core architecture

### 2.1 `IBaritone` implementation (`a`)
Fields (`a.java:60-78`): `hn` (GameEventHandler), `fc` (PathingBehavior), `ez` (LookBehavior), `lc` (InputOverrideHandler), `jm` (BuilderProcess), `ke` (InventoryPauser), `cr` (ElytraProcess group), `lf` (PathingControlManager), `ks` (SelectionManager), `hm` (CommandManager), `ly` (PlayerContext), `fo` (WorldProvider).

Static worker pool (`a.java:57`):
```java
new ThreadPoolExecutor(4, Integer.MAX_VALUE, 60L, TimeUnit.SECONDS, new SynchronousQueue<Runnable>())
```
Unbounded max pool + direct hand-off queue: any burst of `execute()` creates threads instead of queueing (relevant to failure modes, §8).

Constructor wiring (`a.java:83-110`): `hn`, `lf`, `fo`, `ks`, `hm` are constructed here; behaviors register through:
```java
// a.java:92-95
this.a(ez::new);  // look
this.a(fc::new);  // pathing
this.a(ex::new);  // inventory
this.a(lc::new);  // input override  (register order is significant)
```
```java
// a.java:123-127
private <T extends co> T a(Function<a, T> object) {
    object = object.apply(this);
    this.a.a((co)object);   // registers into PathingControlManager
    return object;
}
```
`a.java:158-160`: `public static e a() { return c.a(); }` — settings accessor used everywhere (e.g. `a.a().blocksToDisallowBreaking`, `hv.java:151`).

### 2.2 Process contract (`co`, `kv`)
```java
// co.java:11-32
public interface co {
    boolean a();                    // isActive
    cx a(boolean, boolean);         // onTick(calcFailed, isSafeToCancel) -> PathingCommand
    boolean b();                    // isSafeToCancel
    void a();                       // onLostControl / cancel
    default double a() { return -1.0; }   // priority
    default String a() { ... }      // display name
    String b();                     // toString
}
```
`kv.java` (abstract base) only stores `final a a` (baritone) and `final ly a` (player context) and fixes `b() = false` (`kv.java:25-28`).

Priority overrides in this build are sparse — `co` default is `-1.0`; only `ke.java:58`, `ju.java:638`, `ju.java:1033`, `jk.java:122` override `double a()`. `kf/jt/jv/jx/kb/kc/jm` do **not** override it (verified by `double a()` search), so they arbitrate at `-1.0` and ordering falls back to the comparator's stable behavior. Flagged: this is surprising vs. upstream Baritone; possible CFR duplicate-signature renaming, but no static evidence of another name exists.

### 2.3 Arbitration (`lf.b()` = onTick pump)
`lf.java:77-114`:
1. Save previous process; null active.
2. Prune inactive from the `HashSet`, move currently active to front.
3. `co::a` priority sort, `reversed()`.
4. For each: `co.a(Objects.equals(co, prev) && lf.a.a.b, lf.a.a.d())`; **throw** `IllegalStateException` if a still-active process returns `null` command; skip canceled-command (`cy.f`) entries.
5. Select first non-null command; cancel the rest.
6. With no command: stop pathing.
`lf.java:117-144` then switches on `PathingCommand.a`: re-path (`fc.a(goal)`), keep path (`fc.a = true`), set goal only, etc.
`cancelAll` (`lf.java:48-60`) throws `IllegalStateException(co.a() + " stayed active after being cancelled")` if a process fails to cancel — a hard failure mode.
`lg.java` (the `bt` listener) drives this only during the tick phase (`bp.a.a`), and gates `cancelOnGoalInvalidation` on case 4 vs case 5 transitions.

### 2.4 Pathing behavior and executor
- `fc` (PathingBehavior) owns the goal, the current `jf` executor, and internal path-finder threads; `lg` calls into it with `baritone.a.a().cancelOnGoalInvalidation`.
- `jf` (`public final class jf implements cn, eb`, `jf.java:71` ctor `jf(fc, bw)`) holds: `public final bw a` (current path), index `a`, ticks `b/c`, `Double a` (cost so far), `Integer a` (recalc counter), `boolean a` (safe-to-cancel), `public HashSet<BlockPos> a/b/c`, `ly a` (player context), and renders/advances the path. Full body verified.
- `cn` = `IPathExecutor`; `bw` = `IPath`; `by` = `Goal`.

---

## 3. A* pathfinding engine

### 3.1 Search classes
- `hp` — abstract search. Fields: `dy a` (start), ints `a/b/c` (start), `by a` (goal), `ht a` (ToolSet), visited `Long2ObjectOpenHashMap<hr> a`, node pair, best-node array cache, `volatile boolean b` (cancel), and cost scratch buffers. Table constants `hp.java` `static final double[] a = {1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 10.0}`. Single-use guard: `final synchronized ei a(long, long)` throws `"Path finder cannot be reused!"` once `b` is set.
- `ho` — the only concrete subclass (A*): ctor `ho(dy, int, int, int, by, lu, ht)` (`ho.java:38-42`), overrides `Optional<bw> a(long,long)` (`ho.java:44-45`). Full body verified: computes min/max Y from `dimensionType().minY()/height()`, seeds start `hr` with `g = 0` and `c = heuristic`, allocates a binary heap, a `double[]` cost buffer sized to `lu` positions, handles chunk-border loading (`lv`/`lt`), clamps movement costs, and maintains an LRU array of best nodes per position class.
- `hr` — node: `int a/b/c` (x/y/z), `double a` heuristic, `double b` g-cost (initialized `1000000.0`), `double c` combined, `hr a` parent, `int d` heap index. Ctor throws `IllegalStateException` on NaN heuristic (`hr.java:23-32`); hashes via `dy.a(x,y,z)`.
- `hs` — open set binary min-heap: `hr[] a = new hr[1024]`, size field, doubling `Arrays.copyOf`, sift-up compares `hr.c > hr.c`, `a(hr)` sets `hr.d` then bubbles up.

Visited set is the `Long2ObjectOpenHashMap` (sized by `pathingMapDefaultSize`, tuned by `pathingMapLoadFactor`), **not** a `HashSet<BlockPos>`.

### 3.2 Movement costs
- `ck` (4097-entry precomputed table): `a = ck.a(1.25)`, `b = ck.a(0.25)`, `c = a - b`; per-tick factor `a(int n) = (Math.pow(0.98, n) - 1.0) * -3.92`.
- `hv` (MovementHelper) canBreak/canWalkThrough gates: `blocksToDisallowBreaking` setting, `ICE`, `InfestedBlock`, neighbor tests (`hv.java:147-152`), falling-block and liquid rules with `avoidUpdatingFallingBlocks`, `strictLiquidCheck` (`hv.java:154-170`), block-state classification via `jj` (`hv.java:188-200`), plus the big block classes list in the import header (192 block types referenced).
- 13 movement classes `iv…jc` (all `public final class X extends hu`), each computing a per-target cost `public final double a(ht)`. Example sprint-style `iv`:
```java
// iv.java:49-50
public final double a(ht ht2) {
    return iv.a(ht2, ((hu)this).a.a, ((hu)this).a.b, ((hu)this).a.c, this.b.a, this.b.c);
}
// iv.java:63 … static double a(ht,int,int,int,int,int)
// iv.java:127 final = var15_16 + hv.a(var0, var4_4, var2_2 + 2, var5_5, true);
```
with early `return 1000000.0` unreachable/infinite-cost branches at `:71,74,86,91,95,100,121,125`, and `ImmutableSet.of(...)` exclusions at `:57`. `iy`, `jb`, `jc` expose additional `static double a(ht,int,int,int[,int,int])` helpers. `hu` (base) stores current `d a`, player context `ly a`, `hx a` (MovementState), origin/destinations, `Double a` (cost), `List<BlockPos>` to break/place, `Set<dy> a` (to walk through), and per-movement `Boolean a` (safe-to-cancel).
- Diagonal moves, parkour, descend, and fall movement classes (iw/ix/iy/iz/ja/jb/jc) all funnel through `hv.a(...)` collision/fall checks; `cl` = `IMovement`.

### 3.3 Goals
`by` (Goal) contract with 11 concrete impls `bz…cj`; `ho` calls `by.a(x,y,z)` for the heuristic. In `hp/ho`, heuristic+`hr` combined cost orders the open set.

### 3.4 Chunk-border pathing
`ho` keeps a frontier of nodes at chunk borders, requests the neighboring chunk through `lu` (world cache) and replays a partial slice, so a path can be extended into not-yet-loaded chunks. Verified in the `ho` body (main loop + border fetch + best-node cache). Chunk load/unload packets are captured at `MixinClientPlayNetHandler` (`handleLevelChunkWithLight` RETURN, `handleForgetLevelChunk` HEAD/RETURN, `handleBlockUpdate`, `handleChunkBlocksUpdate`), and `MixinClientChunkProvider`/`MixinChunkArray` hook the client chunk storage itself.

---

## 4. World perception and offline chunk caching

- `fl` (scanner, singleton `fl.a`, `chunkRange = 10`) walks loaded chunks through a `dz` block-optional-meta lookup; `dy` (BetterBlockPos) is the coordinate type used throughout.
- `fo` / `o` / `fn`: per-world BlockState/Chunk cache provider writing under `baritone/` world dirs; `dw` (and `kq`, `dx`, `ks`) layers handle selection/region storage; `ks` = selection manager.
- Chunk packets are the cache's data source (`MixinClientPlayNetHandler` handlers above) — block updates incrementally patch cached chunks without full reloads.
- `MixinLootContextBuilder`/`MixinLootTable` interaction is used to evaluate drop tables offline (needed for mining/schematic logic without server round-trips).
- Settings that shape perception: `chunkRange`, `chunkCaching`, `repackCacheIndex`, `disconnectOnLost`, `blockReachDistance` (registry lives in `e.java`).

---

## 5. Process arbitration and MineProcess

### 5.1 Process mapping
| Class | Role |
|---|---|
| `jt` (`cq`) | CustomGoalProcess |
| `jv` (`cs`) | ExploreProcess |
| `jx` (`ct`) | FarmProcess |
| `kb` (`cu`) | FollowProcess |
| `kc` (`cv`) | GetToBlockProcess |
| `kf` (`cw`) | MineProcess |
| `jm` (`cp`) | BuilderProcess |
| `ke` | InventoryPauserProcess |
| `ju` (`cr`) | ElytraProcess (with `kj` ElytraBehavior, `kn` NullElytraProcess) |

`kf` fields: `dz a` (ore lookup), `List<BlockPos> a/b` (targets / blacklist), `Map<BlockPos,Long> a` (failure times), `dy a` (center), `kg a` (context), `int a` (max locations), `int b` (tick counter).

### 5.2 Goal recalculation (`kf.java:130-136`)
```java
this.b++;
if (this.b % n3 == 0) {                                  // n3 = mineGoalUpdateInterval
    ht ht2 = new ht(((kv)this).a, true);
    baritone.a.a().execute(() -> this.a(object5, ht2));  // off-thread scan
}
```
Runs on the shared pool, not the tick thread — results are reconciled on the next `onTick`.

### 5.3 `legitMine` branch (`kf.java:138-159`)
Bounded ±10 cube around the player: membership in `dz`, diagonal gating (`legitMineIncludeDiagonals`, distance² ≤ 2.0 to an already-listed ore), visibility `el.a(ctx, pos, 20.0).isPresent()`, then:
```java
kf.a(new ht(...), ores, dz, mineMaxOreLocationsCount, this.b, object4);
```
Completion check: if available space > 0 and valid-item count (`getNonEquipmentItems().stream().filter(a::a).mapToInt(ItemStack::getCount).sum()`) ≥ threshold → notify `"Have N valid items"` and finish.

### 5.4 Failure handling
`blacklistClosestOnFailure` blacklists the nearest unreachable target (`List<BlockPos> a` blacklist + `Map<BlockPos,Long> a` timestamps); user notification gated by `notificationOnMineFail`. Lava avoidance is not a hardcoded process rule but emerges from movement cost (`hv` liquid checks, `ck` costs) and `blocksToAvoid`-family settings — cite `hv.java:154-170`.

---

## 6. Input simulation, look math, inventory, anti-cheat

- Input: `lc` (InputOverrideHandler, `ed` interface) with `eu` = `Input` snapshot; `MixinEntity.moveRelative` HEAD/RETURN rewrites movement vector; `MixinLivingEntity.jumpFromGround` HEAD forces jump input.
- Look: `ez` (LookBehavior) with rotation requests `ek` (`Rotation`, yaw/pitch state) and `fb` (`ez.a` wrapper that caches `super.b(rotation)` into `this.a`); `MixinLivingEntity` redirects `getYRot()`/`getLookAngle()` during jump/elytra so server-visible rotation matches the simulated one.
- Inventory: `ex` (InventoryBehavior) + `ht` (ToolSet, `public final jh a` at `ht.java:90`); item validity predicates used by MineProcess; `MixinPlayerController` exposes `destroyDelay`, `destroyBlockPos`, `isDestroying`, and invokes `ensureHasSentCarriedItem` — direct control of mining cadence below vanilla timing.
- Anti-cheat tactics visible in code: per-tick rotation smoothing via `ek` (set yaw/pitch deltas), sprint/mayfly override to keep server and client input state consistent (`MixinClientPlayerEntity.java:67-96`), controlled packet cadence through `MixinNetworkManager`, and `blocksToDisallowBreaking` to avoid illegal break attempts.
- Rendering: `lb/ld` (IRenderer/PathRenderer) reads `jf` path + goals; `MixinWorldRenderer.render` RETURN and `MixinRenderType/RenderPipelines` shadows hook custom path rendering. `MixinEntityRenderManager` covers debug/entity rendering.

---

## 7. Commands and settings

- Chat interception: `MixinClientPlayNetHandler.sendChat` HEAD, cancellable → command parsing; suggestion interception in `MixinCommandSuggestionHelper.updateCommandInfo`; clickable-chat handling in `MixinScreen.defaultHandleGameClickEvent`.
- `hm` = CommandManager, `bd` = ICommandManager; `t`/`r` = ICommand/Command; args `af<T>` with subclasses `aa…ap`; 36 commands including `goto, mine, farm, build, explore, follow, goal, sel, settings, help, waypoints, thisway, tunnel, surface, click, come, eta, invert, path, proc, render, repack, saveall, reloadall, blacklist, litematica, axis, explorefilter, forcecancel, gc, pickup, find, version, elytra` (`fv…hl`), plus the trimmed `FollowCommand`.
- Settings registry `e.java` (452 lines): typed `b<Boolean>`, `b<Double>`, `b<Enum>` descriptors with names like `allowBreak`, `allowBreakAnyway`, `cancelOnGoalInvalidation`, `blacklistClosestOnFailure`, `notificationOnMineFail`, `mineGoalUpdateInterval`, `legitMine`, `legitMineIncludeDiagonals`, `mineMaxOreLocationsCount`, `blocksToDisallowBreaking`, `strictLiquidCheck`, `avoidUpdatingFallingBlocks`, `chunkRange`, `pathingMapDefaultSize`, `pathingMapLoadFactor`, rotation/mirror settings.
- Persistence `em.java` (281 lines): load/save to `settings.txt` (seen at bootstrap `c.java:27`), with a save-all/reload-all command pair.

---

## 8. Hidden tricks, bottlenecks, failure modes

1. **Unbounded thread growth**: `SynchronousQueue` + `Integer.MAX_VALUE` max pool (`a.java:57`) — bursts create threads; no backpressure.
2. **Hard arbitration invariants**: an active process returning `null` throws (`lf.java:92-106`); cancel failures throw (`lf.java:48-60`). Any misbehaving process crashes the tick path.
3. **Single-use finder**: reusing a completed search throws (`hp` guard). Recalc must allocate a fresh `ho`.
4. **Mangled decompilation traps**: duplicate field names produce impossible initializers (`public int a = new hr[1024]`, `public HashSet<BlockPos> c = true`, `boolean a = new hr[a.length]`) — do not quote as source; they are CFR artifacts of duplicate `a` members (see header comments "Duplicate member names").
5. **Off-thread scan races**: `mineGoalUpdateInterval` schedules `this.a(...)` on the pool; concurrent goal mutation is reconciled only via `onTick`, a classic latency/race source (`kf.java:130-136`).
6. **Chunk-border stall**: pathing depends on chunk packets arriving; forbidden/dimension changes can stall `ho` at a border (behavior verified in `ho` body).
7. **Elytra/native dependency**: `km` wraps `NetherPathfinder` (`km.a()` at `:169` = `isThisSystemSupported()`), i.e., native library gate; elytra process degrades without it.
8. **Priority flatness observed**: most processes at `-1.0` (§2.2), meaning arbitration depends on registration order/comparator stability rather than declared priorities — likely intentional in this repack, but a behavioral divergence risk.

---

## 9. Rebuild blueprint

1. **Bootstrap**: mod init → settings registry (`e`/`em`) → provider (`BaritoneProvider`) → per-player `IBaritone` (`a`).
2. **Event core**: GameEvent (`bk/bs`), TickEvent (`bp` with phase), cancelable chat (`br/bg`), listener registry on a GameEventHandler (`hn`) + `lf`-registered `bt` listener (`lg`).
3. **Process layer**: `co`/`kv` contract, priority externalized (fix the flat-priority issue by restoring per-process priorities), `PathingCommand`, `lf` pump with strict cancel semantics.
4. **Pathfinding**: `Goal` (`by`), A* (`hp/ho/hr/hs`), `IPath`/`IPathExecutor` (`bw/jf`), movement costs (`ck/hv/iv…jc`), chunk-border resume.
5. **World layer**: world/chunk cache providers (`fo/o/fn`) fed by `ClientPacketListener` mixins; scanner (`fl`) with `chunkRange`.
6. **Behavior layer**: input override (`lc/eu`), look (`ez/ek/fb`), inventory/tools (`ex/ht`), rendering (`lb/ld`).
7. **Modules**: mine (`kf`), builder (`jm`), farm (`jx`), explore (`jv`), follow (`kb`), getToBlock (`kc`), goal (`jt`), elytra (`ju/kj/kn/km`).
8. **Command/settings UX**: command manager (`hm/bd`), 36 commands, args (`af`), suggestion + clickable chat mixins.

---

## 10. Evidence trail

| Evidence | ID |
|---|---|
| `open_binary` | `ev_84383e5d8a25e7335580af0471badc8a44e33697966133f3afd08ece1ce761c4` |
| `extract_artifact` | `ev_592bfd98cf159b75ada7c9db069d8da1767a934c64b92aae20a5a663026c4f41` |
| `inspect_artifact` | `ev_1c3ffa090d01a1b42f8e2e304ef5b47483a196d137174504e5253490c681ca37` |

### Limitations
- Class/field/method names are obfuscated; all role names are inferred from structure and call sites.
- CFR duplicate-member mangling makes some initializers syntactically invalid; interpreted, never quoted as literal source.
- No Mojang/Yarn mappings applied; vanilla member names inside mixin targets are from the artifact's own string constants.
- Nested `xz/*` internals of `nether-pathfinder-1.6.jar` were not analyzed; only the wrapper (`km`) is covered.
- Priority values for several processes rest on absence-of-override evidence (static only); runtime arbitration was not executed.
