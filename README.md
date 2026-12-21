# Ex Fake Player

**English** | [简体中文](README_zh.md)

A real fake-player testing framework for **Minecraft 26.3 / Fabric** dev environments (`runServer`).

Package: `com.lisheng.exfakeplayer` · Mod ID: `exfakeplayer` · Version: `26.3-0.1.0` · Fabric Loader `0.19.5` · Fabric API `0.161.0+26.3` · Loom `1.17.21` · Java 25

Every fake player is a **real `ServerPlayer`** joined through `PlayerList#placeNewPlayer` (with playerdata loaded the same way vanilla's `PrepareSpawnTask` does), backed by a real `ServerGamePacketListenerImpl` and a custom `SimulatedClient`. It sits in the server player list, fires login/logout flows, keeps playerdata/stats persistence, and is indistinguishable from a human player to other mods. All actions go through the real packet handling chain (`ServerGamePacketListenerImpl#handle*`).

---

## What you get

| Capability | Details |
| --- | --- |
| Real players, one or many | Real `ServerPlayer` + `ServerGamePacketListenerImpl` + simulated connection; `/efp spawn` creates any number; playerdata is loaded before `placeNewPlayer` via `PlayerList#loadPlayerData` + `player.load(TagValueInput)` (like `PrepareSpawnTask#spawn`), so inventory survives reconnects |
| Key simulation | `key tap/press/hold/down/up`; movement keys write `xxa/zza/jumping` and drive server physics, action keys inject real packets; sneak/sprint are reported through `ServerboundPlayerInputPacket(Input)` (26.3 removed `PRESS/RELEASE_SHIFT_KEY`) |
| Vanilla GUI automation | `ServerboundContainerClickPacket` (26.3 `ContainerInput` + `HashedStack`) → `AbstractContainerMenu#clicked`: left/right/shift/throw/throw_all/pickupall/clone/offhand/swap:N/double/`find:<item>`/`-999` (click outside), QUICK_CRAFT drag; plus menu buttons, anvil rename, book & quill, sign, beacon, villager trade; `recipe` resolves `RecipeDisplayId` via `RecipeManager#listDisplaysForRecipe` → `ServerboundPlaceRecipePacket` |
| Creative inventory | `ServerboundSetCreativeModeSlotPacket`: `creativegive` / `creativeset` (slots 1-45, SNBT supported) |
| Vehicles | `ride` (`ServerboundInteractPacket(entityId, hand, location, shift)`), `dismount` (`ServerboundPlayerInputPacket` sneak), `vehiclemove` (`ServerboundMoveVehiclePacket.fromEntity`), `paddle` (`ServerboundPaddleBoatPacket`) |
| Block breaking | `ServerboundPlayerActionPacket` START → local progress accumulation via `getDestroyProgress` → STOP/ABORT (`handlePlayerAction`) |
| Block & entity interaction | `useon` (`ServerboundUseItemOnPacket`), `use`/`useair` (`ServerboundUseItemPacket`), `attack` (`ServerboundAttackPacket`), `interact`/`interactat` (`ServerboundInteractPacket` with relative hit location), `swing` (`ServerboundPunchPacket.INSTANCE`) |
| Death & respawn | `kill` → `respawn` (`ServerboundClientCommandPacket.PERFORM_RESPAWN` → `PlayerList#respawn`; the controller rebinds to the new `ServerPlayer` via `connection.player`) |
| Render request channel | Server `render` / `assert render` → Fabric `CustomPacketPayload` channel `exfakeplayer` → connected client; the client renders off-screen with the 26.3 pipeline (`EntityRenderDispatcher#extractEntity/submit` → `SubmitNodeStorage` → `FeatureRenderDispatcher#prepareFrame/renderAllFeatures` in its own `RenderPass` → `copyTextureToBuffer` readback), writes 5-view PNGs or OBJ+MTL+skin and answers with the results (400-tick timeout server side) |
| dump | `/efp dump <name> full/nbt/cap/mem/state/history` as JSON (+SNBT); `cap` enumerates Fabric Data Attachments by reflection |
| Scripting | Line-based DSL (`<serverDir>/exfakeplayer/scripts/*.exfp`), `/efp script run`, variables/loops/waits/assertions/capture |
| Fault injection & deterministic random | `net delay/reorder/clear/status`, `random seed/next` (rewrites the `AtomicLong` LCG state of `level.getRandom()`) |
| Test extension SPI | `ExFakePlayerTestPlugin` via `ExFakePlayerTestPluginEvent.registerListener(...)` or ServiceLoader: actions / assertions / capture prefixes / fixtures |

---

## Requirements & build

- **JDK 25** (Gradle toolchain, path registered in `gradle.properties`), Gradle 9.5.1 (wrapper included), Fabric Loom `1.17.21`, Fabric Loader `0.19.5`, Fabric API `0.161.0+26.3`, Minecraft `26.3` (unobfuscated official names, no mappings declaration)

```bash
cd 26.3exfakeplayer

./gradlew --offline build          # -> build/libs/exfakeplayer-26.3-0.1.0.jar
./gradlew --offline runServer      # dev server, working dir run/
./gradlew --offline runClient      # dev client, working dir runClient/
```

Notes:

- `splitEnvironmentSourceSets()`: server code lives in `src/main/java`, client code (commands, auto-join, network receivers) in `src/client/java`; the dedicated server never loads client classes.
- `run/` is already a ready-to-use test server: `eula.txt`, `server.properties` (port 25565, `enable-rcon=true`, `rcon.port=25590`, `rcon.password=efptest`, `online-mode=false`, `enforce-secure-profile=false`, `white-list=false`, `max-players=16`, `max-tick-time=-1`), `config/` (yvanchuxiuzhen configs) and `mods/yvanchuxiuzhen-0.1.0.jar` (copied from `D:\programs\coding\yvanchu26.3\yvanchuxiuzhen\build\libs`). Ready when the log shows `Ex Fake Player loaded (Minecraft 26.3 / Fabric)` and `Done (...)`.
- `runClient/` is a separate working directory and its mod list must match the server's registries: copy `run/mods/*.jar` into `runClient/mods/` (Fabric registry sync kicks clients that are missing entries). `_test/run_render_flow.sh` does this copy for you.
- Stop the server with `RCON_PORT=25590 node _test/rcon.cjs "stop"` (or type `stop`). When running `runServer` in the background redirect stdin to `/dev/null`; do not keep it alive with `tail -f /dev/null | java ...`, or orphan processes pile up after shutdown.

### One-command regression

With the server up:

```bash
_test/run_regression.sh
# copies examples/*.exfp into run/exfakeplayer/scripts/ and runs them sequentially;
# server dir defaults to run (override with EFP_SERVER_DIR), RCON_PORT defaults to 25590
```

Measured results (`26.3-0.1.0`, 2026-12-18, `./gradlew --offline runServer` + `yvanchuxiuzhen-0.1.0.jar`):

| Script | Result | Coverage |
| --- | --- | --- |
| `smoke263.exfp` | **PASS 16/16** | spawn / gamemode / fill / teleport / creative slot / persistent data / container set+capture / block & health observation / dump state |
| `full263.exfp` | **PASS 55/55** | look + hold forward / jump + sneak / mining / chest: containerset + openblock + menuslot + shift click + close / blockdata merge (brewing stand `BrewTime`) / summon husk + attack / effect capture / chat + chat assert / random / net fault / fixture arena + cleanup / reconnect keeps inventory |
| `net_fault263.exfp` | **PASS 23/23** | `net delay 2 2` + `net reorder on` teleport & chest sync, `net clear`, reconnect keeps inventory (`creativegive emerald 5`) and container state |
| `lang263.exfp` | **PASS 19/19** | `require mod yvanchuxiuzhen`, `set/calc/loop`, chat assert, `useair`, op true/false, dump (history/nbt/full/cap/mem), `kill` → `assert dead` → `respawn` → `assert alive` |
| `fixture263.exfp` | **PASS 23/23** | `fixture arena/platform/player`, `server tag ... add/remove`, `cleanup entities tag:`, `cleanup blocks`, effect cleared by `fixture player` |
| `yvanchu263.exfp` | **PASS 11/11** | integration with `yvanchuxiuzhen`: fake player does `op true` then `cmd yvanchu levelup`; `capture ... cap:yvanchuxiuzhen:persistent_data.player_data.jingjie` verifies realm increase, `power > 0`, `assert cap yvanchuxiuzhen:persistent_data` |
| `skip263.exfp` | **SKIPPED** | `require mod mod_that_does_not_exist` ends the script as SKIPPED |

147 assertions pass in total plus 1 SKIPPED script. Each runId writes `run/exfakeplayer/scripts/results/<runId>.json/.log/.xml` and `suite_<ts>.json`.

### Client rendering & visual regression flow

With the server up, `_test/run_render_flow.sh` runs the full client-side closed loop (it starts a dev client with `EFP_CLIENT_AUTOJOIN=1`, waits until it is online, runs the suites below and finally kills only the client it started; the server stays up):

```bash
_test/run_render_flow.sh
# 1) render263.exfp        server script -> client renders 5 views + exports OBJ
# 2) vis_pass.exfp  #1     first assert render records baselines/vis263_case/front.png, second compares
# 3) vis_pass.exfp  #2     compares against the existing baseline
# 4) vis_fail_demo.exfp    golden armor -> expected FAILED with actual.png + diff.png
# 5) vis_pass.exfp  #3     passes again after the demo
```

Measured results (`26.3-0.1.0`, 2026-12-21, dev client on OpenGL / NVIDIA, `runClient` auto-join):

| Step | Result | Details |
| --- | --- | --- |
| `EFP_CLIENT_TEST_PLAYER=rendertarget ./gradlew --offline runClient` | **PASS** | auto-connects, renders `front/left/back/top/iso` 512 px PNGs + `model.obj` (288 v / 72 quads) + `model.mtl` + `skin.png`, exits with code 0 about 2 s after joining |
| `render263.exfp` | **PASS 2/2** | `rendertarget render views 512` → `client render done: rendered 5 views into ...`; `rendertarget render obj` → `OBJ exported: .../model.obj (72 faces)` |
| `vis_pass.exfp` #1 | **PASS 10/10** | baseline recorded (`baselines/vis263_case/front.png`), then `diff=0.001736 (<= 0.020000)` |
| `vis_pass.exfp` #2 | **PASS 11/11** | `diff=0.000492` and `0.003834` — both `<= 0.020000` |
| `vis_fail_demo.exfp` | **FAILED as designed** | golden armor: `diff=0.314030 (> 0.020000)`, writes `actual.png` + `diff.png` |
| `vis_pass.exfp` #3 | **PASS 11/11** | recovers after the fail demo |
| `/efp render rendertarget views 384` / `obj` (RCON) | **PASS** | remote request `#1`/`#2` completed by the online client and logged by `RenderRequests` |
| `_test/run_regression.sh` re-run | **PASS** | 147 assertions + 1 SKIPPED, unchanged |

---

## Commands (`/exfakeplayer`, alias `/efp`)

All commands require permission level 2 (`Commands.LEVEL_GAMEMASTERS`). Brigadier command tree:

```
/efp spawn <name> [<x> <y> <z>] | remove <name> | list | info <name> | pos <name>
/efp diag <name> | menu <name> | recipecheck <name>

/efp key <name> <tap|press|hold|down|up> <key> [times] [interval]
    key: forward/back/left/right/jump/sneak/sprint/attack/use/drop/drop_all/swap_offhand/swing
/efp look <name> <yaw> <pitch> | lookat <name> <x y z> | move <name> <x y z>
/efp mine <name> [<x> <y> <z>] | use <name> [holdTicks] | useon <name> <x y z> [face]
/efp attack <name> [entity] | interact <name> [entity] | interactat <name> [entity] [rx ry rz]
/efp slot <name> <0-8> | drop <name> [all] | swap|swing <name>
/efp chat <name> <message...> | cmd <name> <command...>

/efp openmenu <name> <inventory|crafting> | openblock <name> <x y z> | recipe <name> <recipeId> [shift]
/efp click <name> <slot|find:item|-999> [left|right|shift|throw|throw_all|pickupall|offhand|swap[:N]|clone|double|middle]
/efp drag <name> <slots e.g. 1,2,3 or 1-9> [left|right|middle]
/efp find <name> <itemId> | close <name>
/efp button <name> <buttonId> | rename <name> <text...>
/efp editbook <name> <hotbarSlot> <page1|page2|...>
/efp sign <name> <x y z> <front|back> <line1> [line2] [line3] [line4]
/efp beacon <name> <effectId|none> [secondary] | trade <name> <index>
/efp pickitem <name> <slot>          (26.3: sends PickItemFromBlock/Entity at crosshair target)

/efp kill <name> | respawn <name>
/efp gamemode <name> <survival|creative|adventure|spectator>
/efp creativegive <name> <itemId> [count] [snbt...]
/efp creativeset <name> <slot 1-45> <itemId> [count] [snbt...]
/efp ride <name> [entity] | dismount <name> | vehiclemove <name> <x y z> | paddle <name> <left> <right>
/efp op <name> <true|false>
/efp dump <name> [full|nbt|cap|mem|state|history]
/efp render <name> [views|obj] [size] [views]
/efp run <name> <action ...>

/efp script run <file> [continue] [--json] | script list | script status | script stop <runId>
/efp selftest
```

Notes:

- Creative slots `1-45`: 1-4 crafting, 5-8 armor, 9-35 main inventory, 36-44 hotbar, 45 offhand.
- `assert slot <i>` / `capture ... slot:<item>` use player inventory container indices (hotbar 0-8, main 9-35, armor 36-39, offhand 40).
- SNBT example: `creativegive bot minecraft:diamond_sword 1 {display:{Name:"Test"}}` (`display.Name` maps to the `custom_name` component; other tags go into `custom_data`).

Client command (requires a real client in a world):

```
/efpclient render views <player> [size] [views]
/efpclient render obj <player>
/efpclient render list
```

---

## Client rendering: views, OBJ, visual regression

All client exports run on the client render thread and write into `<runClient>/exfakeplayer/`:

- `renders/<player>_<timestamp>/` — `front.png`, `left.png`, `back.png`, `top.png`, `iso.png` (512 px default, 64–2048), or `model.obj` + `model.mtl` + `skin.png` for OBJ export
- `baselines/<name>/<view>.png` — recorded automatically by the first `assert render` for that baseline
- `renders/<player>_<timestamp>_compare/` — `actual.png`, and `diff.png` when pixels differ (red = differing pixels, grey = matching pixels)

Ways to trigger a render:

- client commands: `/efpclient render views <player> [size] [front,left,back,top,iso]`, `/efpclient render obj <player>`, `/efpclient render list`
- server command: `/efp render <fakeplayer> [views|obj] [size]`
- script action: `rendertarget render views 512`, `rendertarget render obj` (waits for the client round trip)
- script assertion: `assert render [player] <view> <baseline> <threshold>` — renders one view on the connected client and compares it with `baselines/<baseline>/<view>.png`; the first call records the baseline and passes. A pixel counts as different when alpha differs by more than 8 or a colour channel differs by more than 8 (both fully transparent = equal); the assertion fails when `diff > threshold` and leaves `actual.png` + `diff.png` behind.
- auto-test environment variables: `EFP_CLIENT_AUTOJOIN=1` (connect after ~20 s and stay online), `EFP_CLIENT_TEST_PLAYER=<fakeplayer>` (auto-connect, render 5 views + OBJ after 60 ticks in the world, then exit), `EFP_CLIENT_TARGET=host:port` (default `127.0.0.1:25565`)

Notes:

- Rendering is asynchronous: the render passes are recorded immediately, pixels are fetched with `CommandEncoder#copyTextureToBuffer` into a mapped `GpuBuffer`, and the PNG is written in the callback run by `RenderSystem.executePendingTasks()` a frame or two later. The `render` action/command/assert waits for that round trip or the 20 s timeout.
- Views are lit with `Lighting.Entry.ENTITY_IN_UI` and `LightCoordsUtil.FULL_BRIGHT`; the player model (plus armor layers, cape/sleeves, nametag and shadow pieces) is drawn on a transparent background, no world terrain. At 512 px two consecutive renders of the same bot differ by ~0.05–0.4 % of pixels (edge antialiasing), well below the usual 0.02 threshold.
- OBJ export does not need the GPU: it walks `PlayerModel` cubes directly (`model.root().visit(...)` over `ModelPart.Cube#polygons`, 12 cubes → 72 quads / 288 vertices, `y = 1.5 - y` flip for Blender) and copies `skin.png` from `TextureManager` (`DynamicTexture#getPixels()` for downloaded skins, `ReloadableTexture#loadContents(...)` for vanilla default skins).

---

## Java API

```java
import com.lisheng.exfakeplayer.api.*;

ActionResult r = ExFakePlayerApi.spawn(server, "bot1", server.overworld(), 0.0D, 65.0D, 0.0D);

ExFakePlayerApi.get(server, "bot1").ifPresent(bot -> {
    bot.look(0, 0);
    bot.holdKey(FakeKey.FORWARD, 40);
    bot.execute("mine 10 63 5", result -> LOGGER.info("mine result: {}", result.message()));
    bot.execute("click find:minecraft:stone left");
    bot.dump("cap");
});

// action event (Fabric: static listener registration, no global event bus)
FakePlayerActionEvent.registerListener(e ->
        LOGGER.info("{} -> {} = {}", e.getPlayerName(), e.getAction(), e.getActionResult()));
```

`execute()` accepts the same action syntax as commands/scripts and returns an `ActionResult` (`SUCCESS` / `STARTED` / `FAILED` / `CANCELLED` + `message()` + `data()`).
Also available: `ExFakePlayerApi.remove(server, name)`, `list(server)`, `runScript(server, scriptName, source, initiator, failFast)`.

---

## Test extension SPI (plugins)

Other mods can extend actions/assertions/capture/fixtures through `com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin` without touching this framework. Loading (both work together, deduplicated by `id()`):

- **Event subscription (Fabric)**: in your `ModInitializer`; the framework posts the event once during `ServerLifecycleEvents.SERVER_STARTING`, before any command/script runs:

  ```java
  public class MyMod implements ModInitializer {
      @Override public void onInitialize() {
          ExFakePlayerTestPluginEvent.registerListener(event -> event.register(new MyTestPlugin()));
      }
  }
  ```

- **ServiceLoader**: ship `META-INF/services/com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin` containing the implementation class name (public no-arg constructor).

Plugins register on `TestExtensions`:

```java
public final class MyTestPlugin implements ExFakePlayerTestPlugin {
    @Override public String id() { return "mymod-tests"; }

    @Override public void register(TestExtensions x) {
        x.action("mymod:heal", (ctx, args) -> {
            ctx.player().setHealth(ctx.player().getMaxHealth());
            return ActionResult.success("healed");
        });
        x.capture("mymod:", (ctx, field) -> {                       // capture hp bot mymod:health
            if ("health".equals(field)) return Float.toString(ctx.player().getHealth());
            throw new IllegalArgumentException("unknown key " + field);
        });
        x.assertion("mymodhp", (ctx, args) -> ActionResult.success("ok")); // assert mymodhp bot > 10
        x.fixture("mymodmark", (ctx, args) -> ActionResult.success("fixture done")); // bot fixture mymodmark
    }
}
```

Built-in actions/assertions/fixtures take precedence; use namespaced names (e.g. `mymod:xxx`). The 26.3 build ships **no** built-in `yvanchuxiuzhen`/artifact-specific plugin; `examples/yvanchu263.exfp` demonstrates integration through generic features (`cmd` + `capture ... cap:<attachment>.<nbtPath>`).

---

## Script DSL

Scripts live in `<serverDir>/exfakeplayer/scripts/` (`.exfp`). Results go to `scripts/results/<runId>.log` (plus `.json`/`.xml`).

```text
# comment
despawn demo_bot
spawn demo_bot at 2 200 2
wait 20
server gamemode creative demo_bot
server fill 0 199 0 4 199 4 minecraft:stone
demo_bot move 2.5 200 2.5
demo_bot mine 2 199 0
demo_bot assert block 2 199 0 minecraft:air
demo_bot key hold forward 10
demo_bot dump full

set acc 0
loop 3 as i {
    calc acc ${acc} + 2
    demo_bot chat iter ${i}
}
assert var acc 6
capture px demo_bot x
capture pz demo_bot z
demo_bot assert pos ${px} 200 ${pz} 0.5

demo_bot waituntil pos 10 64 10 1.0 timeout 200
waituntil block 10 63 5 minecraft:stone timeout 100
waituntil demo_bot alive timeout 100
log tick=${tick} rand=${rand:1:100}
```

Statements:

- Global: `spawn <name> [at x y z]`, `despawn <name>`, `wait <ticks>`, `say <text>`, `log <text>`, `stop`, `server <command...>`, `require mod <modId>` (ends the script as `SKIPPED` when absent), `assert ...`
- Variables: `set <name> <value...>`, `calc <name> <expr...>`, `capture <var> ...`
  - Player capture fields: `x/y/z/yaw/pitch/health/food/xp/selectedslot/vehicle/alive`, `slot:<itemId>`, `count:<itemId>`, `pd:<key>` (exfakeplayer's own persistent attachment), `state:<snapshotKey>`
  - `cap:<capabilityNameContains>.<field>` — finds a Fabric Data Attachment on the player by identifier/class substring; reads a Java getter/field, or, when the value is a `CompoundTag`, navigates an NBT path (dots + `[n]`). Example: `capture jj xiu_bot cap:yvanchuxiuzhen:persistent_data.player_data.jingjie`
  - World observation: `capture <var> e:<selector> health|type|name|x|y|z|alive|effect:<id>|effectamp:<id>`, `capture <var> block <x> <y> <z> <nbtPath>` (block entity `saveWithFullMetadata`, e.g. `BrewTime`, `Items[0].id`), `capture <var> container <x> <y> <z> <slot>`
  - Substitution: `${name}`, `${tick}`, `${rand:min:max}`
- Assertions: `assert var <name> <expected>` / `assert var <name> <op> <value>`; `assert block`; `assert blocknbt`; `assert container`; `assert entity ... exists|notexists|health|effect`; plugin assertions
- Player assertions (`<name> assert ...`): `alive|dead|held <item>|inv <item> [minCount]|slot <i> <item>|menuslot <i> <item>|cursor <empty|itemId>|menu <name>|health <op> <value>|pos <x> <y> <z> [tol]|block <x y z> <id>|cap <nameContains>|chat <text...>|riding|notriding`
- Loops: `loop <count> [as <var>] { ... }`
- Test state control: `useair [times]`, `sneak <on|off|toggle>`, `pdset <key> <value>` / `pdget <key>`, `blockdata merge <x y z> <snbt>`, `containerset <x> <y> <z> <slot> <item> [count] [snbt]`, `cooldown clear [itemId|all]`, `fixture platform|arena|player|playerdata`, `cleanup entities tag:|type:|@e[...]`, `cleanup blocks ...` (max 32768), `random seed|next`, `net delay|reorder|clear|status`, `disconnect` / `reconnect`, `render ...`
- Conditional wait: `waituntil <condition...> [timeout <ticks>]` (default 600 ticks)
- Failure policy: stop on first failure by default; `continue` keeps going.

Notes:

- `blockdata merge` only affects keys the block entity's `loadAdditional` actually reads (e.g. `BrewTime` on `minecraft:brewing_stand`, `lit_time_remaining` on furnaces); arbitrary draft keys are not persisted by vanilla block entities.
- `assert chat` is player-scoped (`<player> assert chat <text>`) and checks the chat received by that fake player's simulated client.

---

## Structured results & CI

- `results/<runId>.json` / `.xml` (JUnit) / `.log`; machine-readable launch ack: `efp script run <file> --json [continue]`.
- Sequential runner: `node _test/run_suite.cjs smoke263.exfp full263.exfp` (env `RCON_HOST / RCON_PORT` default 25575 — use 25590 for the 26.3 test server / `RCON_PASS / EFP_SUITE_TIMEOUT`). `_test/run_regression.sh` wraps copying + running the 7 bundled scripts.

### Fault injection & deterministic random

- `random seed <long>` rewrites the `AtomicLong` seed of `level.getRandom()`: `(seed ^ 0x5DEECE66DL) & (2^48-1)`.
- `random next <double>` fixes the low 27 bits of the target, enumerates 2^21 candidates, inverts two LCG steps and sets the closest state (error ≤ 2^-26).
- `net delay/reorder` queues clientbound packets in the simulated client (same-tick delivery can be reversed); `net clear` delivers them immediately.
- `reconnect` removes the player (server saves playerdata) and spawns it again with the same UUID/position/game mode; `spawn` loads playerdata like vanilla login, so inventory and container state persist (`net_fault263.exfp` asserts this).

---

## dump output

`/efp dump <name> full` writes JSON `{dumpedAt, serverTick, kind, identity, data}` into `run/exfakeplayer/dumps/`:

- `identity`: name/uuid/entityId/dimension/pos/rotation/alive/health/maxHealth/absorption/food/saturation/xpLevel/xpProgress/gameMode/selectedSlot/onGround/sneaking/sprinting/swimming/fallFlying/deathTime, `blockPos`, `attributes`, `effects[]`, `tags[]`, `inventory` (non-empty slots incl. `custom_data` NBT)
- `dump full`: `nbt` (`saveWithoutId` → `TagValueOutput`), `state`, `menu`, `capabilities` (Fabric attachment enumeration), `memory` (JVM memory/GC/threads/class loading + player object field tree), `history`, `client` (simulated client stats + `packetTypes`); also writes `*_full.snbt`
- `dump nbt` / `mem` / `state` / `history` / `cap` output the individual sections.

---

## How it works (26.3 / Fabric specifics)

1. **Real join**: `new ServerPlayer(server, level, new GameProfile(uuid, name), ClientInformation.createDefault())`; like vanilla `PrepareSpawnTask#spawn`, restore playerdata with `PlayerList#loadPlayerData(new NameAndId(uuid, name))` + `player.load(TagValueInput.create(...))`, then `PlayerList#placeNewPlayer(new Connection(PacketFlow.SERVERBOUND), player, new CommonListenerCookie(profile, 0, ClientInformation.createDefault(), false))`. Offline UUID = name UUID of `OfflinePlayer:<name>`.
2. **Simulated client**: `SimulatedClient` reflects an `EmbeddedChannel` into `Connection.channel`; clientbound packets accumulate in the outbound queue and are drained by `pump()`:
   - `ClientboundPlayerPositionPacket`: first `connection.resetPosition()` (syncs the listener's `firstGood/lastGood` to the already-teleported position — in 26.3 `handleAcceptTeleportPacket` continues into `handlePlayerPositionChange`, whose speed check otherwise loops `moved too quickly → teleport` forever), then `handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(id, x, y, z, yRot, xRot))` and `handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket())` (26.3 only accepts player actions/interactions after the client reports loaded).
   - Chat: `ClientboundSystemChatPacket` (overlay flagged), `ClientboundPlayerChatPacket` (`unsignedContent` or `body.content()`), `ClientboundDisguisedChatPacket`.
   - Screens/slots: `ClientboundOpenScreenPacket`, `ClientboundSetHeldSlotPacket`; disconnect: `ClientboundDisconnectPacket`.
   - Fault injection queues outbound packets until `tick(serverTick)` or `clearNetworkFault()`.
3. **Tick driving**: `ServerTickEvents.START_SERVER_TICK` → `tickPre()` (key input → `xxa/zza/jumping/setShiftKeyDown/setSprinting`, then `player.doTick()`); `END_SERVER_TICK` → `tickPost()` (client tick/pump, GUI/vehicle tick, send `ServerboundMovePlayerPacket.PosRot(x, y, z, yRot, xRot, onGround, horizontalCollision)` and then `ServerboundClientTickEndPacket.INSTANCE`). **26.3 rule**: at most one position-carrying move packet per tick, terminated by `ServerboundClientTickEndPacket`, otherwise the next move packet is rejected with `Invalid move player packet received` and the bot is kicked.
4. **Keys & actions**: movement keys write inputs; action keys call `PlayerActions` (`attack` → `ServerboundAttackPacket`; `interact`/`interactat` → `ServerboundInteractPacket(entityId, hand, location, shift)` with entity-relative location; `swing` → `ServerboundPunchPacket.INSTANCE`; `sneak`/`dismount` → `ServerboundPlayerInputPacket(new Input(..., shift, sprint))`; `useon` → `ServerboundUseItemOnPacket(hand, BlockHitResult, sequence)`; `use`/`useair` → `ServerboundUseItemPacket(hand, sequence, yRot, xRot)`).
5. **Mining**: `ServerboundPlayerActionPacket` START, local progress by `getDestroyProgress`, STOP after completion / ABORT on timeout.
6. **GUI**: `ServerboundContainerClickPacket(containerId, stateId, (short) slot, (byte) button, ContainerInput, changedSlots, HashedStack)` → `handleContainerClick` → `AbstractContainerMenu#clicked`; sends an empty `changedSlots` map and `HashedStack.EMPTY` carried item — the server click logic runs for real and `broadcastChanges()` syncs the result back. `ContainerInput` values: `PICKUP`, `QUICK_MOVE`, `THROW` (button 0 = one, 1 = stack), `PICKUP_ALL`, `SWAP` (40 = offhand), `CLONE`, `QUICK_CRAFT` (button = stage | (type << 2)).
7. **Persistent data**: Fabric Data Attachment (`exfakeplayer:persistent_data`, CompoundTag, `persistent(CompoundTag.CODEC)`, `copyOnDeath()`); `dump cap` reflects `AttachmentRegistryImpl.attachmentRegistry`; `capture cap:` supports Java object fields and `CompoundTag` NBT paths.
8. **Random control**: `RandomControl` reflects the `AtomicLong` seed of `level.getRandom()` (`LegacyRandomSource`).
9. **Network channel**: Fabric `CustomPacketPayload` (`PayloadTypeRegistry.clientboundPlay()/serverboundPlay()`, payloads `render_request`/`render_result`/`compare_request`/`compare_result`); server side `ServerPlayNetworking.send/registerGlobalReceiver`, client side `ClientPlayNetworking` in `ExFakePlayerClient`; `RenderRequests` keeps a pending table with a 400-tick timeout.
10. **Client off-screen rendering (26.3 pipeline)**: on the client render thread a job calls `EntityRenderDispatcher#extractEntity(entity, 1.0F)` once, then per view builds a `CameraRenderState` (eye position; rotation-only `viewRotationMatrix` pushed onto `RenderSystem.getModelViewStack()`; `orientation` = conjugate of the view rotation) and a `Projection` (`setupPerspective(0.05, 100, 35°, size, size)` uploaded through its own `ProjectionMatrixBuffer` + `RenderSystem.setProjectionMatrix`). The entity is submitted with camera-relative offsets (`state.x - eye.x`, ...) into a private `SubmitNodeStorage` (classic transparency phases); `GameRenderer#featureRenderDispatcher()` (`prepareFrame` + `renderAllFeatures`) draws into a private `TextureTarget` (`RGBA8_UNORM` + `D32_FLOAT`, cleared to transparent / depth 0.0) inside its own `RenderPass` with `RenderSystem.bindDefaultUniforms`. Projection buffer, modelview stack, shader lights and fog are restored afterwards. The colour texture is read back via `CommandEncoder#copyTextureToBuffer` into a mapped `GpuBuffer`; the callback (`NativeImage#setPixelABGR`, rows flipped, written as PNG) frees buffer and target. Shader lights use `Lighting.Entry.ENTITY_IN_UI`, `state.lightCoords` is forced to `LightCoordsUtil.FULL_BRIGHT`; nametag and shadow pieces come from the extracted state. `ObjExporter` needs no GPU: it visits `model.root()` and writes every `ModelPart.Cube` polygon, exporting `skin.png` from `DynamicTexture#getPixels()` or `ReloadableTexture#loadContents(...)`.
11. **26.3 runtime pitfalls fixed during the port**:
    - `handleAcceptTeleportPacket` → `handlePlayerPositionChange` speed check → call `connection.resetPosition()` first;
    - second position packet in the same tick gets kicked → send `ServerboundClientTickEndPacket`;
    - the `moved too quickly` loop freezes the server main thread (RCON timeouts);
    - `PlayerList#remove` saves playerdata but `placeNewPlayer` does not load it → `spawn` loads playerdata itself (like `PrepareSpawnTask`), otherwise reconnects lose the inventory;
    - 26.3 sends player chat as `ClientboundPlayerChatPacket` instead of SystemChat → chat capture handles it;
    - `GameRules`/weather/time were rewritten: `GameRules.SPAWN_MOBS/ADVANCE_TIME/ADVANCE_WEATHER/MOB_GRIEFING`, `WeatherData`, `/time set 1000`;
    - zombies/skeletons burn in daylight (a fresh zombie captures 19 health) → tests use a husk or a helmet.

---

## Differences vs the 1.21.1 NeoForge version / 26.3 specifics

- **Client rendering**: `ViewRenderer` / `CompareRenderer` / `ObjExporter` are ported to the 26.3 SubmitNodeCollector / `FeatureRenderDispatcher` pipeline (see "How it works" #10). Rendering, compare and OBJ export are asynchronous only in the readback step; the `runClient` auto-join, auto-test and remote request paths are verified (`_test/run_render_flow.sh`).
- **SPI events**: Fabric has no global event bus → `ExFakePlayerTestPluginEvent.registerListener(...)` / `FakePlayerActionEvent.registerListener(...)` replace NeoForge's `@EventBusSubscriber`.
- **Data attachments**: NeoForge attachments/capabilities → Fabric `AttachmentType` + registry reflection; NeoForge `getPersistentData()` → the `PersistentData` attachment.
- **`blockdata merge`** only modifies keys read by the block entity's `loadAdditional` (e.g. `BrewTime` on a brewing stand).
- **`pickitem`** sends `ServerboundPickItemFromBlockPacket` / `ServerboundPickItemFromEntityPacket` at the crosshair target (the slot argument is kept for compatibility).
- **`sneak` / `dismount`** use `ServerboundPlayerInputPacket(Input)` (no `PRESS/RELEASE_SHIFT_KEY` in 26.3).
- **`assert chat` is player-scoped** (`<player> assert chat <text>`); there is no server-level `assert chat`/`chatnot`.
- **`recipe`** resolves a `RecipeDisplayId` via `RecipeManager#listDisplaysForRecipe`; recipes without a display entry fail.
- **No built-in `yvanchuxiuzhen`/artifact plugin**: generic `cmd` + `capture cap:` NBT path integration is verified (`yvanchu263.exfp`).
- **Server properties**: `enforce-secure-profile=false` in the test server (`bot chat` is unsigned; the log tags it `[Not Secure]`).
- **Game rule names** are snake_case in 26.3 (`spawn_mobs`, `mob_griefing`, `advance_time`, `advance_weather`); `fixture arena` uses the new typed constants.

---

## Known limitations

- `runClient/` must contain the same mods as the server (`run/mods/*.jar`) or Fabric registry sync rejects the client. The bundled `run/server.properties` uses `white-list=false` and `max-players=16` so a real dev client can join alongside fake players.
- Off-screen views contain only the player model (plus armor layers, cape/sleeves, nametag and shadow pieces) on a transparent background, with the pose extracted at job time (`partialTicks = 1.0`) and fixed camera-relative lighting; world terrain is not rendered. Shader option `improvedTransparency` does not affect the off-screen path (it always uses classic phases).
- `assert render` needs an online real client; without one the request fails immediately with `no real client connected`. Use `_test/run_render_flow.sh` or start `EFP_CLIENT_AUTOJOIN=1 ./gradlew --offline runClient`.
- `/efpclient render ...` chat commands enqueue the same render jobs as remote requests (job path covered by the auto-test and remote runs), but the chat command itself was not exercised by an automated test.
- Offline servers show the default skin for fake players.
- `/efp cmd` executes with the fake player's permission level; run `/efp op <name> true` before mod commands that require OP (writes `ops.json`).
- Vehicles: `vehiclemove` is a packet-driven teleport-style sync; `paddle` only sends the paddle animation packet — no full client boat physics.
- `fixture arena` uses the vanilla `/time set 1000` command; `fixture playerdata` deletes playerdata then respawns (and `spawn` loads playerdata, so deleting it yields a fresh character).
- `waituntil` reuses assertion conditions.
- `cleanup blocks` is capped at 32768 blocks; `fixture platform/arena` only touch loaded chunks around the bot.

---

## Layout

```
26.3exfakeplayer/
├─ build.gradle / gradle.properties / settings.gradle   Loom 1.17.21 + Gradle 9.5.1 wrapper + Java 25 toolchain
├─ src/main/java/com/lisheng/exfakeplayer/
│  ├─ ExFakePlayerMod.java            main entrypoint (ModInitializer: network/commands/events/plugins)
│  ├─ api/                            public API (spawn/remove/get/list/runScript/ActionResult/FakeKey/event)
│  │  └─ test/                        test extension SPI (ExFakePlayerTestPlugin/TestExtensions/TestContext/event)
│  ├─ command/ExFakePlayerCommand.java /efp command tree (Brigadier)
│  ├─ network/ExFakePlayerNetwork.java Fabric CustomPacketPayload channel (render/compare messages)
│  ├─ server/
│  │  ├─ FakePlayerManager            registry + spawn/remove (incl. playerdata loading)
│  │  ├─ FakePlayerController         player facade (tickPre/tickPost/scheduler/history/rebind)
│  │  ├─ SimulatedClient              simulated client (EmbeddedChannel injection/teleport ack/chat capture/fault injection)
│  │  ├─ PersistentData               player persistent NBT (Fabric Data Attachment)
│  │  ├─ RenderRequests               server → client render/compare request table
│  │  ├─ ServerDiagnostics            diag/recipecheck
│  │  ├─ action/                      keys/actions/mining/GUI/vehicles/fixtures/scheduler/random/raycasts
│  │  ├─ dump/DumpService             identity/NBT/attachments/memory dump (CapabilityAccess reflects attachment registry)
│  │  ├─ plugin/PluginManager         test plugin registry (ServiceLoader + event)
│  │  └─ script/                      DSL parser/runner/manager (ScriptParser/ScriptRunner/ScriptManager)
│  └─ util/                           file & text helpers
├─ src/main/resources/fabric.mod.json mod metadata (version ${version} expanded)
├─ src/client/java/com/lisheng/exfakeplayer/client/
│  ├─ ExFakePlayerClient.java         client entrypoint (ClientModInitializer)
│  ├─ ClientSetup.java                /efpclient commands, auto-join/automation, remote request receiver, async job queue
│  ├─ ViewRenderer.java               26.3 off-screen multi-view rendering (SubmitNodeStorage/FeatureRenderDispatcher + async readback)
│  ├─ CompareRenderer.java            visual regression: baseline record / pixel diff / diff.png
│  ├─ ObjExporter.java                PlayerModel -> OBJ+MTL+skin.png
├─ examples/                          smoke263 / full263 / net_fault263 / lang263 / fixture263 / yvanchu263 / skip263 / render263; visual/vis_pass + vis_fail_demo
├─ _test/                             rcon.cjs / run_suite.cjs / run_regression.sh / run_render_flow.sh
└─ run/                               test server working dir (eula/server.properties/config/mods/yvanchuxiuzhen-0.1.0.jar; world & logs generated locally)
```
