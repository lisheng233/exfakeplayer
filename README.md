# Ex Fake Player

**English** | [简体中文](README_zh.md)

A real fake-player testing framework for **Minecraft 1.21.1 NeoForge** dev environments (`runServer` / `runClient`). Spawn real `ServerPlayer` bots, drive them with human-like input (keys, GUIs, mining, vehicles), inspect their state (including NeoForge data attachments and JVM memory), export renders, and script everything.

Package: `com.lisheng.exfakeplayer` · Mod ID: `exfakeplayer` · License: GPL-3.0

---

## What you get

| Capability | Details |
| --- | --- |
| Real players, one or many | Real `ServerPlayer` joined through `PlayerList#placeNewPlayer` (fires NeoForge login events, has stats/advancements/attachments) |
| Key simulation | `key tap/press/hold/down/up` with duration, repeat count and interval; movement keys drive server physics, action keys inject real `Serverbound*Packet`s |
| Vanilla GUI automation | Real `ServerboundContainerClickPacket`s through `AbstractContainerMenu#clicked`: all vanilla menus, 2x2/3x3 crafting, shift-move, swap, drop, drag (QUICK_CRAFT), cursor ops incl. click-outside (-999), recipe placement, anvil rename, book/sign text, beacon, villager trade, pick-item |
| Block & entity interaction | Full block-breaking flow (START → progress → STOP like a real client), use-on, entity attack/interact/`interactAt`, item use (incl. holding), creative item slots with SNBT |
| Death & respawn | `kill` then `respawn` via `PERFORM_RESPAWN` click path |
| Vehicles | Mount/dismount boats & minecarts, boat driving (W/S throttle, A/D steering) through `ServerboundMoveVehiclePacket`, paddle & passenger input packets |
| Rendering & export | Bots are synced to real clients; client-side off-screen render exports 5-view PNGs and OBJ+MTL+skin; **server scripts can request a connected client to render and return results** over a custom channel |
| dump | Full state: `full/nbt/cap/mem/state/history` as JSON (+SNBT); attachments are enumerated from the NeoForge attachment registry; memory includes JVM heap/pools/GC and the player object field tree |
| Scripting | Line-based DSL with variables (`set/calc/capture`, `${var}`, `${tick}`, `${rand:min:max}`), `loop N as i`, `waituntil` conditions with timeout, assertions, `/efp script run` |

---

## Requirements & build

- JDK 21, ModDevGradle `2.0.144`, NeoForge `21.1.249` (Minecraft 1.21.1)
- `org.gradle.java.home` is intentionally not pinned in this repository — point Gradle at a JDK 17 (e.g. add `org.gradle.java.home=<path-to-jdk17>` to `gradle.properties` locally).

```bash
./gradlew build          # -> build/libs/exfakeplayer-1.21.1-0.2.0.jar
./gradlew runServer      # dev server
./gradlew runClient      # dev client
```

Server prerequisites for testing: `run/eula.txt` with `eula=true`, `online-mode=false`, `spawn-protection=0`, `max-tick-time=-1`. RCON is convenient for headless automation — `_test/rcon.cjs` is a minimal client and `_test/run_selftest.sh` shows the whole loop.

### One-command selftest

```bash
./gradlew runServer
# in the server console:
/efp selftest
```

Expected: `STATE: COMPLETED successes=39 failures=0` in `run/exfakeplayer/scripts/results/selftest_1.log`.

---

## Commands (`/exfakeplayer`, alias `/efp`)

All commands require permission level 2. Fake-player names are tab-completed.

```
/efp spawn <name> [x y z]            spawn at position (default: command source position)
/efp remove <name> | list | info <name> | pos <name>
/efp diag <name>                     runtime diagnostics (tick/entity tracking/game mode counters)
/efp menu <name> | recipecheck <name>

/efp key <name> <tap|press|hold|down|up> <key> [times] [interval]
    keys: forward/back/left/right/jump/sneak/sprint/attack/use/drop/drop_all/swap_offhand/swing
/efp look <name> <yaw> <pitch> | lookat <name> <x y z> | move <name> <x y z>
/efp mine <name> [x y z]             full breaking flow (crosshair target when omitted)
/efp use <name> [holdTicks] | useon <name> <x y z> [face]
/efp attack|interact <name> [entity] | interactat <name> [entity] [rx ry rz]
/efp slot <name> <0-8> | drop <name> [all] | swap|swing <name>
/efp chat <name> <message...> | cmd <name> <command...>

/efp openmenu <name> <inventory|crafting> | openblock <name> <pos>
/efp recipe <name> <recipeId> [shift]
/efp click <name> <slot|find:item|-999> [mode]   (-999 = click outside: drop cursor)
/efp drag <name> <slots e.g. 1,2,3 or 1-9> [left|right|middle]
/efp find <name> <item> | close <name>
/efp kill <name> | respawn <name>
/efp gamemode <name> <survival|creative|adventure|spectator>
/efp creative give <name> <itemId> [count] [snbt...]        (no OP needed)
/efp creative set <name> <slot 1-45> <itemId> [count] [snbt...]   (air clears)
/efp ride <name> [entity] | dismount <name>
/efp dump <name> [full|nbt|cap|mem|state|history]
/efp render <name> [views|obj] [size]    ask a connected runClient to render and return results
/efp run <name> <action ...>             generic action channel (same syntax as scripts)
/efp script run <file> [continue] | list | status | stop <runId>
/efp selftest
```

Client-side command (executed on the client):

```
/efpclient render views <player> [size] [front,left,back,top,iso,...]
/efpclient render obj <player>
/efpclient render list
```

Output: `<client gameDir>/exfakeplayer/renders/<player>_<timestamp>/` (`front/left/back/top/iso.png`, or `model.obj` + `model.mtl` + `skin.png`).

**Remote render loop**: with a real client online, `/efp render <bot>` (or script action `render`) sends a request over `exfakeplayer:main`; the client renders off-screen and returns the file list. Client automation:

```bash
EFP_CLIENT_AUTOJOIN=1 ./gradlew runClient                              # auto-connect after the main menu settles
EFP_CLIENT_TEST_PLAYER=rendertarget ./gradlew runClient                # auto-connect, render, exit (CI)
EFP_CLIENT_AUTOJOIN=1 EFP_CLIENT_TARGET="[::1]:25565" ./gradlew runClient
```

---

## Java API

```java
ActionResult r = ExFakePlayerApi.spawn(server, "bot1", server.overworld(), new Vec3(0, 65, 0));
ExFakePlayerApi.get(server, "bot1").ifPresent(bot -> {
    bot.look(0, 0);
    bot.holdKey(FakeKey.FORWARD, 40);
    bot.execute("mine 10 63 5", result -> LOGGER.info("mine: {}", result.message()));
    bot.dump("cap");
});

NeoForge.EVENT_BUS.addListener((FakePlayerActionEvent e) ->
        LOGGER.info("{} -> {} = {}", e.getPlayerName(), e.getAction(), e.getActionResult()));
```

`execute()` accepts the same action syntax as commands/scripts.

---

## Test plugin SPI

Other mods can extend the framework without touching its sources via
`com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin`. Loading happens through **either**:

- **NeoForge event** — listen for `ExFakePlayerTestPluginEvent` on `NeoForge.EVENT_BUS`
  (fired once at `ServerStartingEvent`, before commands/scripts run):
  ```java
  @Mod.EventBusSubscriber(modid = "mymod", bus = Mod.EventBusSubscriber.Bus.FORGE)
  public final class MyEvents {
      @SubscribeEvent
      public static void onTestPlugins(ExFakePlayerTestPluginEvent event) {
          event.register(new MyTestPlugin());
      }
  }
  ```
- **ServiceLoader** — ship `META-INF/services/com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin`
  containing your implementation class (public no-arg constructor).

Plugins with the same `id()` are de-duplicated, so registering through both paths is safe.
A plugin registers into `TestExtensions`:

```java
public final class MyTestPlugin implements ExFakePlayerTestPlugin {
    public String id() { return "mymod-tests"; }

    public void register(TestExtensions x) {
        x.action("mymod:heal", (ctx, args) -> {
              ctx.player().setHealth(ctx.player().getMaxHealth());
              return ActionResult.success("healed");
          })
         .capture("mymod:", (ctx, key) -> switch (key) {           // capture hp bot mymod:health
              case "health" -> Float.toString(ctx.player().getHealth());
              default -> throw new IllegalArgumentException("unknown key " + key);
          })
         .assertion("mymodhp", (ctx, args) -> {                     // assert mymodhp bot > 10
              // args = [player, op, value]; ctx.player() is null for server-level asserts
              return ActionResult.success("ok");
          })
         .fixture("mymodmark", (ctx, args) -> ActionResult.success("fixture done")); // fixture mymodmark
    }
}
```

Built-in actions/assertions/fixtures take precedence; use namespaced names (`mymod:xxx`) to avoid collisions.
A complete, buildable example mod lives in `examples/plugin-demo/` (it registers a demo action, capture,
assertion and fixture through both loading paths); the `fabaokuozhan` integration
(`fabaobind/fabaounbind/fabaostatus`, `fabao:stage`, `assert fabao stage ...`) is itself a plugin and is
skipped automatically when that mod is absent.

Build the example (requires the official-mapped dev jar described in `examples/yvanchuxiuzhen/README.md`):

```bash
JAVA_HOME=<JDK17> ./gradlew -p examples/plugin-demo jar
# then copy examples/plugin-demo/build/libs/efp-plugin-demo-0.1.0.jar into <server>/mods/
```

---

## Script DSL

Scripts live in `<serverDir>/exfakeplayer/scripts/*.exfp`; results are written to `scripts/results/<runId>.log`.

```text
despawn demo_bot
spawn demo_bot at 2 200 2
wait 20
server gamemode survival demo_bot
server fill 0 199 0 4 199 4 minecraft:stone
demo_bot move 2.5 200 2.5
demo_bot mine 2 200 0
demo_bot assert block 2 200 0 minecraft:air
demo_bot key hold forward 10

# variables & expressions
set acc 0
loop 3 as i {
    calc acc ${acc} + 2
    demo_bot chat iter ${i}
}
assert var acc 6
capture px demo_bot x
capture pz demo_bot z
demo_bot assert pos ${px} 200 ${pz} 0.5

# conditional wait (polls every tick, default 600t timeout)
demo_bot waituntil pos 10 64 10 1.0 timeout 200
waituntil block 10 63 5 minecraft:stone timeout 100
log tick=${tick} rand=${rand:1:100}
```

Statements:
- Global: `spawn <name> [at x y z]`, `despawn`, `wait`, `say`, `log`, `stop`, `server <cmd>`, `require mod <modId>`, `assert block <x y z> <id>`, `assert var <name> <expected>` / `assert var <name> <op> <value>`
  - `require mod <modId>`: if the mod is absent the run finishes as `SKIPPED` (CI treats it as skipped, not failed)
- Variables: `set`, `calc` (arithmetic `+ - * / %`, parentheses), `capture <var> <player> <field>`
  - capture fields: `x/y/z/yaw/pitch/health/food/xp/selectedslot/vehicle`, `slot:<item>`, `count:<item>`, `state:<snapshotKey>`, `pd:<persistentDataKey>`, `cap:<attachmentNameContains>.<field>` (matches registry key, data class or interface; getter first)
  - substitution: `${name}` (undefined fails the script), `${tick}`, `${rand:min:max}`
- World observation (no `/data get` needed):
  - `capture <var> e:<selector> health|alive|type|name|x|y|z|effect:<effectId>|effectamp:<effectId>` — vanilla target selectors like `@e[tag=boss,limit=1]`; `effect:` returns remaining ticks (0 if absent), `effectamp:` the amplifier (-1 if absent)
  - `capture <var> block <x> <y> <z> <nbtPath>` — block-entity NBT including `NeoForgeData`, dot keys and `[n]` list indices, e.g. `NeoForgeData.craftSuccess`, `Items[0].id`
  - `capture <var> container <x> <y> <z> <slot>` — item id in a container slot (`minecraft:air` when empty)
  - `assert entity <selector> exists|notexists|health <op> <v>|effect <effectId> <op> <ticks>` — failure messages always print the actual value
  - `assert blocknbt <x> <y> <z> <nbtPath> [<op>] <value>` — numeric compare when both sides parse as numbers, else `= == != contains`
  - `assert container <x> <y> <z> <slot> <itemId|empty>`
  - `assert render [player] <view> <baseline> <threshold>` — off-screen view render + baseline diff (see "Visual regression"); a missing baseline is recorded automatically
- Loops: `loop <count> [as <var>] { ... }`
- Test-state control (player actions, no manual `/data` or cooldown waits):
  - `useair [times]` — always sends `ServerboundUseItemPacket` (no block/entity raycast), guaranteed in-air right click
  - `sneak <on|off|toggle>` — explicit sneak via real `PRESS/RELEASE_SHIFT_KEY` packets
  - `pdset <key> <value>` / `pdget <key>` — player persistent NBT; value auto-typed as bool/int/long/double/string
  - `blockdata merge <x> <y> <z> <snbt>` — same effect as `/data merge block`
  - `containerset <x> <y> <z> <slot> <item> [count] [snbt]` (or `<x,y,z>` as one token) — write/clear a container slot (`empty`/`air` clears)
  - `cooldown clear [itemId|all]` — clear item cooldowns for back-to-back skill tests
  - `fixture platform <radius>` — stone platform under the bot (clears 3 blocks above it)
  - `fixture arena [radius]` — clear weather/time, difficulty NORMAL, `doMobSpawning/doDaylightCycle/doWeatherCycle=false`, plus an isolated platform (default radius 8)
  - `fixture player` — reset inventory/effects/cooldowns/persistent data/health and teleport back to spawn
  - `cleanup entities tag:<tag> | type:<entityId> | @e[...]` — discard matching entities (players are skipped)
  - `cleanup blocks <x1> <y1> <z1> <x2> <y2> <z2>` — fill the region with air (max 32768 blocks)
  - `random seed <long>` / `random next <double>` — test-only control of `ServerLevel.random`
    (vanilla LCG state via reflection, production-safe, no Mixin): `random next 0.9` makes the next
    `nextDouble()` ≈0.9, so a 20% recipe fails deterministically; `random next 0.01` succeeds
  - `net delay <ticks> [jitter]` / `net reorder <on|off>` / `net clear` / `net status` — simulated
    client packet delay, jitter and same-tick reordering (clientbound); `net clear` flushes pending
  - `disconnect` / `reconnect` — drop the fake player's connection, or disconnect + re-login with the
    same UUID/position/game mode to verify playerdata, container and attachment resync
- Conditional wait: `waituntil <player> <condition...> [timeout <ticks>]`, `waituntil block|blocknbt|entity|container|var <condition...> [timeout]`, or `<player> waituntil <condition...>`
- Player assertions: `assert alive|dead|held <item>|inv <item> [count]|slot <i> <item>|menuslot <i> <item>|cursor <empty|itemId>|menu <name>|health <op> <v>|pos <x y z> [tol]|block <x y z> <id>|cap <name>|riding [type]|notriding|chat <text...>`
- Render actions (client must be online): `render [target] [views|obj] [size] [front,left,...]`
- Fail policy: stop at first failure by default; `/efp script run <file> continue` to keep going.

Examples: `examples/demo.exfp`, `examples/gui_advanced.exfp` (drag / cursor drop / interactAt), `examples/wait_until_demo/`, `examples/render_test.exfp`, `examples/yvanchuxiuzhen/fabao_upgrade.exfp` + `fabao_skills.exfp` (P1-6 regression suite), `examples/yvanchuxiuzhen/fabao_skill_damage.exfp` (entity health/effect asserts), `examples/yvanchuxiuzhen/fabao_skill_p02.exfp` (useair / sneak / cooldown clear / pdset), `examples/yvanchuxiuzhen/lianqi_assert.exfp` (block NBT / container slot asserts + blockdata/containerset), `examples/yvanchuxiuzhen/fixture_smoke.exfp` (fixture/cleanup, idempotent double run), `examples/yvanchuxiuzhen/plugin_demo.exfp` + `examples/plugin-demo/` (test plugin SPI example mod), `examples/ci/` (pass/fail/skip demos for the CI runner), `examples/visual/` (baseline-diff demos), `examples/network/net_fault.exfp` (packet delay/reorder + reconnect sync).

---

## CI & structured results

Every run writes machine-readable results next to its log:

- `results/<runId>.json` — run state, successes/failures, duration, file paths, and a `cases[]` array.
  Each case has `line`, `type`, `name`, `status` (`OK`/`FAILED`/`CANCELLED`/`SKIPPED`), `message`,
  `startTick`/`endTick`/`durationTicks`, and for assertions `actual`/`expected`/`op`
  (also under `data`). Example failed case:

  ```json
  {"line": 5, "name": "assert var expected 11", "status": "FAILED",
   "message": "var expected is '10' instead of '11'",
   "actual": "10", "expected": "11", "op": "="}
  ```
- `results/<runId>.xml` — JUnit XML (`<testsuite>` with one `<testcase>` per case;
  failures become `<failure>`, cancellations `<skipped>`).

Launch with a machine-readable ack (single-line JSON with `runId`, `json`, `xml`, `log`, initial state):

```text
efp script run <file> --json [continue]
```

Run a sequential CI suite (each script waits for the previous one; exits non-zero on any failure):

```bash
node _test/run_suite.cjs pass_demo.exfp fabao_skill_p02.exfp
# env: RCON_HOST / RCON_PORT / RCON_PASS / EFP_SUITE_TIMEOUT (ms)
# prints PASS/FAIL/SKIP per script with failing script line + actual/expected,
# writes results/suite_<ts>.json, exit code 1 on any failure/timeout
```

Notes: `--json` and `continue` are independent (`--json continue` keeps going after failures).
Suite runs are sequential on purpose — scripts spawn/despawn fake players with fixed names, so
concurrent runs can interfere. Scripts guarded by `require mod <id>` report `SKIP` when the mod is
absent and do not fail the suite.

### Bundled regression suite

`_test/run_regression.sh` copies the current scripts into the dev server and runs the whole suite:

```bash
_test/run_regression.sh
# EFP_SERVER_DIR overrides the default run
```

Current suite (all verified on the yvanchuxiuzhen dev server):

- `fabao_upgrade.exfp` — level-9 furnace + `lianqi=100` (100% success), 星陨·极 (resultType 35) and
  血煞·极 (34) upgrades, plus the deterministic "furnace level too low" failure branch.
- `fabao_skills.exfp` — all 11 active artifact weapons: skill1 damage on an in-range dummy,
  per-skill "far dummy untouched" range assertion, skill2 spot checks (霜月·极 resistance /
  风晶短刃 jump boost). Targets wear helmets so daylight burning cannot pollute health checks.
- `fabao_skill_p02.exfp`, `fabao_liandan.exfp`, `lianqi_assert.exfp`, `fixture_smoke.exfp`,
  `plugin_demo.exfp` — earlier regression scripts (state control, binding/alchemy, block/container
  observation, fixtures, plugin SPI).

Sect scenarios (`sect_defense`, `recruit`) are not part of the suite yet: `yvanchuzongmen`
(+ `diguoshidai`, `yvanchuxiuzhenfulu`, `yvanchujiguan`) is not part of the current dev runtime,
and the recruit flow needs a client-packet round trip. Integrate that stack (plus a zongmen-side
SPI action) before adding those scripts.

### Fault injection & deterministic randomness

- `random seed <long>` sets the vanilla LCG state of the fake player's `ServerLevel.random`;
  `random next <double>` searches a state whose next `nextDouble()` matches the target within
  1e-4 and reports the predicted value. This mutates the `AtomicLong` seed field by type, so it
  works in production SRG too and needs no Mixin (non-vanilla random sources fail explicitly).
  `examples/yvanchuxiuzhen/fabao_upgrade.exfp` uses it to force the 20%-success refining recipe
  to fail (gunpowder output) and then to succeed.
- `net delay/reorder` holds clientbound packets in the simulated client and delivers them on
  later ticks (optionally reversed within a tick); teleport acknowledgements are delayed with
  them. `examples/network/net_fault.exfp` teleports, opens a chest and asserts menu/container
  state under delay+jitter+reorder, then reconnects.
- `reconnect` removes the player and immediately logs in again with the same offline UUID,
  position and game mode; playerdata (inventory) and world containers persist, which the same
  example verifies. A solid block above a chest prevents vanilla from opening it — clear the
  space in fixtures.

### Visual regression

`assert render [player] <view> <baseline> <threshold>` renders one view off-screen on the
connected `runClient` and compares it with a baseline PNG:

- Baselines live in the client game dir: `exfakeplayer/baselines/<baseline>/<view>.png`.
  If the baseline is missing it is recorded automatically (the case passes with `baselineCreated`).
- `threshold` is the allowed ratio of differing pixels (0.0–1.0). Comparison ignores fully
  transparent pixels and uses a per-channel tolerance of 8, so GPU rounding / anti-aliasing
  does not count as a difference (typical pass thresholds: `0.005`–`0.02`).
- On mismatch the case fails and `actual.png` + `diff.png` (changed pixels in red) are written
  under `exfakeplayer/renders/<player>_<timestamp>_compare/`. JSON cases carry
  `actual` (diff ratio), `expected` (threshold), `actualPath`, `diffPath`, `baselinePath`.
- Fake players now use **stable offline UUIDs** (`OfflinePlayer:<name>`), so the client's
  default skin and playerdata stay stable across despawn/spawn. Playerdata persists — clear
  equipment explicitly (or use `fixture player`) when a case must start from a bare state.
- Render once (e.g. `bot render views 512 front`) before recording a baseline so client-side
  skin/texture loading has settled; `examples/visual/vis_pass.exfp` shows the warm-up.
- Requires a connected client: start `runClient` with `EFP_CLIENT_AUTOJOIN=1`.

`_test/run_visual_flow.sh` runs the complete loop (starts server + auto-joining client,
records the baseline, passes twice, runs the full-armor failure demo, then passes again).
Verified result: `e1=0 e2=0 e3=1 e4=0`; the failure demo produced a ~31% diff image with the
armor highlighted.

Examples: `examples/visual/vis_pass.exfp`, `examples/visual/vis_fail_demo.exfp`.

---

## dump output

`/efp dump <name> full` writes to `<serverDir>/exfakeplayer/dumps/`:

- `*_full.json` — identity (position/health/food/xp/mode/attributes/effects/inventory), NBT (`saveWithoutId`), state, menu snapshot, attachments, memory, action history, simulated-client info; plus a `.snbt` file
- `dump cap` — enumerates every attachment type in the NeoForge attachment registry, queries the player, serializes present values (depth 6, cycle-safe)
- `dump mem` — JVM heaps/pools/GC/threads/class loading/uptime and the player object field tree

---

## How it works

1. **Join**: real `ServerPlayer` + real `Connection` + `PlayerList#placeNewPlayer`.
2. **Simulated client**: an `EmbeddedChannel` injected into `Connection` captures all Clientbound packets and answers teleport confirmations; the connection is marked as a fully negotiated NeoForge mock connection (`NetworkRegistry.configureMockConnection`), so mod payloads can be sent during login. The connection is never ticked (no keepalive/floating kicks).
3. **Action injection**: every action constructs the actual `Serverbound*Packet` and calls the public `ServerGamePacketListenerImpl` handlers.
4. **Server physics**: `ServerPlayer#doTick` (normally driven by the connection tick) is driven each tick; movement input goes into `xxa/zza/jumping`, and the result is reported back via `ServerboundMovePlayerPacket.PosRot` through `handleMovePlayer` (landing/fall-damage path included).
5. **Block breaking**: START packet, local progress accumulation, STOP packet at full progress — the server destroys the block in `handleBlockBreakAction`.
6. **GUI**: real container clicks with correct stateId/carried; `openmenu crafting` temporarily places a crafting table (required by `CraftingMenu.stillValid`) and restores air on close; drag uses the QUICK_CRAFT start/add/end protocol.
7. **Vehicles**: boat position is client-authoritative in vanilla; the framework simulates throttled steering and reports through `ServerboundMoveVehiclePacket`, maintaining the listener's `lastVehicle` tracking fields manually.
8. **Creative slots**: real `ServerboundSetCreativeModeSlotPacket` (creative mode only), slots 1–45, full SNBT.
9. **Remote render**: custom NeoForge payload channel (`RegisterPayloadHandlersEvent`); server keeps a request/timeout table (20 s), client renders during the render stage and returns file paths.

---

## Real-mod integration examples

`examples/yvanchuxiuzhen121/` contains end-to-end tests against the **yvanchuxiuzhen 1.21.1** cultivation mod suite, run on NeoForge 21.1.249 with `runServer` + RCON:

- `fabao_upgrade.exfp` — 9-level furnace, 星陨·极/血煞·极 upgrades, furnace-level rejection branch, deterministic random success/failure via `random next`. **85/85 passed.**
- `fabao_skills.exfp` — 11 treasures: skill1 damage/range asserts (near dummy damaged, far dummy untouched), skill2 spot checks. **121/121 passed.**
- `fabao_skill_p02.exfp` — consecutive casts, cooldown gating/clear, pdset/pdget, effect duration/amplifier asserts. **55/55 passed.**
- `fabao_liandan.exfp` — bound-treasure ritual via reflection (`fabaobind/fabaostatus`), attachment capture `cap:IYvanchuxiuzhenData.jingjie`, blood-item custom name components, alchemy. **34/34 passed.**
- `lianqi_assert.exfp` (30/30), `fixture_smoke.exfp` (24/24), `examples/smoke121.exfp` (16/16), `examples/network/net_fault.exfp` (23/23).
- Visual regression: `vis_pass` baseline record + compare, `vis_fail_demo` (golden armor, 33.1% diff) and recovery all behave as expected (e1=0 e2=0 e3=1 e4=0).
- See `examples/yvanchuxiuzhen121/README.md` for 1.20→1.21 script differences (`NeoForgeData`, attribute NBT, item components).

Framework extras used there: `capture cap:...`, `capture pd:...`, `assert chat`, `assert menuslot`, `assert cursor`.

---

## Limitations

- Render export requires a client in-game; server-only environments can still dump.
- Offline servers show default skins (no Mojang texture properties).
- `chat` uses the server broadcast path, skipping 1.21.1 secure-chat signature checks.
- `openmenu crafting` places a temporary crafting table and removes it afterwards; `openblock <pos>` is fully real.
- Boat driving is a simplified client-side physics model (server validates collisions/landing); minecarts follow server physics.
- `creative set` uses InventoryMenu slot numbers (1–45) while script `assert slot <i>` uses inventory indices (hotbar 0–8, main 9–35, armor 36–39, offhand 40).
- `Connection.channel` injection uses reflection in the dev environment and an AccessTransformer declaration for production jars.

---

## Repository layout

```
src/main/java/com/lisheng/exfakeplayer/
├─ ExFakePlayerMod.java        mod entry (commands/tick/lifecycle)
├─ api/                        public API (spawn/get/execute/ActionResult/events)
│  └─ test/                    test plugin SPI (ExFakePlayerTestPlugin/TestExtensions/TestContext/event)
├─ command/                    /efp command tree
├─ server/                     manager, controller, simulated client, diagnostics
│  ├─ action/                  keys, actions, mining, GUI, vehicles, fixtures, scheduler, dispatcher
│  ├─ dump/                    NBT/reflection/attachment/memory dumping
│  ├─ integration/             optional mod integrations (FabaoIntegration/FabaoTestPlugin)
│  ├─ plugin/                  test plugin registry (ServiceLoader + NeoForge event)
│  └─ script/                  DSL parser/runner/manager
└─ client/                     client commands, off-screen 5-view renderer, OBJ exporter
examples/                      demo scripts + yvanchuxiuzhen integration + plugin-demo mod
_test/                         RCON test harness
```

## License

GPL-3.0. See [LICENSE](LICENSE).
