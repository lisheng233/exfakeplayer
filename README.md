# Ex Fake Player

**English** | [简体中文](README_zh.md)

A real fake-player testing framework for **Minecraft 26.3 / Fabric** dev environments (`runServer`).

Package: `com.lisheng.exfakeplayer` · Mod ID: `exfakeplayer` · Version: `26.3-0.3.0` · Fabric Loader `0.19.5` · Fabric API `0.161.0+26.3` · Loom `1.17.21` · Java 25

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
| Scripting | Line-based DSL (`<serverDir>/exfakeplayer/scripts/*.exfp`), `/efp script run`, variables/loops/conditionals/fork-join/waits/assertions/events/capture |
| Tick time control | Mixin into `MinecraftServer` (`exfakeplayer.mixins.json`, registered via `"mixins"` in `fabric.mod.json`): `freeze/unfreeze/step <n>/rate <tps>/sprint/unsprint/stop/status` — freeze the world (scripts keep running), step tick by tick, change TPS, wait-free sprint; script `wait <n> fast` |
| ActionPack continuous actions | `key <key> once|continuous|interval <ticks>` (e.g. `key attack continuous`, `key use interval 4`); `stop` halts every continuous action/key/mining/use (and cancels navigation); `drop [mainhand|offhand|slot:<0-40>] [all]`; `jump` / `wakeup` |
| Server event log | Fabric API callbacks + Mixin hooks write a ring log: join/leave/respawn/dimension/hurt/death/block_break/block_place/use_block/use_item/interact_entity/interact_entity_at/attack_entity/pickup/container_open/close/chat/advancement/sleep/trade; script `clearevents` / `waituntil event` / `assert event ... [count] [contains]` / `capture ... event <type> count|last [field]`; command `/efp events` |
| Simulated client packet assertions | Semantic log of title/subtitle/actionbar/sound/particle/bossbar/screen/game_event plus per-packet-type counts; script `bot assert title|subtitle|actionbar|screen|sound|particle|bossbar|packet ...`, `capture ... title|lastsound|pkt:<Packet>`, `bot packets clear|status` |
| Script control flow & concurrency | `if/elif/else`, `while`, `break/continue` (runtime `loop`), `include`, `fork <label> { }` / `join <label> [timeout N]`; `spawn` supports `at / facing / in <gamemode|dimension>` |
| Assertion/observation library (GameTest style) | `assert blockstate`, `blocktag`, `redstone [dir]`, `item <id|*> count|exists|notexists [near ...]`, `containerempty` / `containercontains`, `entity <sel> count|health|holding|inventory|nbt|touching`, `snapshot <name> [same|diff <n>]`, `mspt`; player `assert effect/attribute/score/advancement`; `capture inv/effect:/effectamp:/attr:/score:/adv:/raycast/mspt/tps`, `e:<sel> nbt <path>`; `assert var <name> contains <text...>` |
| Fixtures & deterministic triggers | `fixture save/paste [at]` (block states + block entity NBT templates), `fixture box`, `fixture clearitems`, `fixture playerstate save|restore`; `trigger randomtick|tiletick|blockevent|update|removeentity`; `snapshot save/clear/list`; commands `/efp trigger`, `/efp snapshot` |
| Server-side pathfinding | `goto` (A*: flat walk / 1-block step-up / drop ≤3), `follow`, `collect`, `lookat entity [eyes|feet|closest]`, `raycast`; writes `zza/yaw/jumping` per tick so vanilla server physics moves the bot; `stop` cancels navigation |
| Fault injection & deterministic random | `net delay/reorder/clear/status`, `random seed/next` (rewrites the `AtomicLong` LCG state of `level.getRandom()`) |
| Test extension SPI | `ExFakePlayerTestPlugin` via `ExFakePlayerTestPluginEvent.registerListener(...)` or ServiceLoader: actions / assertions / capture prefixes / fixtures |

---

## Requirements & build

- **JDK 25** (Gradle toolchain, path registered in `gradle.properties`), Gradle 9.5.1 (wrapper included), Fabric Loom `1.17.21`, Fabric Loader `0.19.5`, Fabric API `0.161.0+26.3`, Minecraft `26.3` (unobfuscated official names, no mappings declaration)

```bash
cd 26.3exfakeplayer

./gradlew --offline build          # -> build/libs/exfakeplayer-26.3-0.3.0.jar
./gradlew --offline runServer      # dev server, working dir run/
./gradlew --offline runClient      # dev client, working dir runClient/
```

Notes:

- `splitEnvironmentSourceSets()`: server code lives in `src/main/java`, client code (commands, auto-join, network receivers) in `src/client/java`; the dedicated server never loads client classes.
- Tick time control and event hooks use Mixin: `src/main/resources/exfakeplayer.mixins.json` (`package: com.lisheng.exfakeplayer.mixin`, `compatibilityLevel: JAVA_25`), registered via `"mixins": ["exfakeplayer.mixins.json"]` in `fabric.mod.json`; 26.3 is unobfuscated so no refmap is needed.
- `run/` is already a ready-to-use test server: `eula.txt`, `server.properties` (port 25565, `enable-rcon=true`, `rcon.port=25590`, `rcon.password=efptest`, `online-mode=false`, `enforce-secure-profile=false`, `white-list=false`, `max-players=16`, `max-tick-time=-1`, `pause-when-empty-seconds=0` — 26.3 vanilla pauses the server tick when empty for 60 s, which stalls scripts and RCON, so automated test servers must set it to 0), `config/` (yvanchuxiuzhen configs) and `mods/yvanchuxiuzhen-0.1.0.jar` (copied from `D:\programs\coding\yvanchu26.3\yvanchuxiuzhen\build\libs`). Ready when the log shows `Ex Fake Player loaded (Minecraft 26.3 / Fabric)` and `Done (...)`.
- `runClient/` is a separate working directory and its mod list must match the server's registries: copy `run/mods/*.jar` into `runClient/mods/` (Fabric registry sync kicks clients that are missing entries). `_test/run_render_flow.sh` does this copy for you.
- Stop the server with `RCON_PORT=25590 node _test/rcon.cjs "stop"` (or type `stop`). When running `runServer` in the background redirect stdin to `/dev/null`; do not keep it alive with `tail -f /dev/null | java ...`, or orphan processes pile up after shutdown.

### One-command regression

With the server up:

```bash
_test/run_regression.sh
# copies examples/*.exfp into run/exfakeplayer/scripts/ and runs them sequentially;
# server dir defaults to run (override with EFP_SERVER_DIR), RCON_PORT defaults to 25590
```

Measured results (`26.3-0.3.0`, re-run 2026-12-21, `./gradlew --offline runServer` + `yvanchuxiuzhen-0.1.0.jar`):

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

### Feature pack regression (P0: tick control / ActionPack / control flow / events & packets; P1: assertions / fixtures & triggers / navigation)

With the server up:

```bash
_test/run_feature_pack.sh
# copies examples/features/*.exfp into run/exfakeplayer/scripts/ and runs them sequentially:
#   P0: tick_control / action_pack / control_flow / events_packets
#   P1: p1_asserts / p1_fixtures / p1_navigation
# env: RCON_PORT (default 25590), EFP_SERVER_DIR (default run)
```

Measured (`26.3-0.3.0`, 2026-12-21, `./gradlew --offline runServer` + RCON 25590; two consecutive runs gave identical results):

| Script | Result | Coverage |
| --- | --- | --- |
| `tick_control.exfp` | **PASS 28/28** (17.2s) | `tick freeze` (bot moves 0 blocks in 10 ticks) → `tick step 5` (>0.3 block) → `tick rate 10/20` → `tick sprint` 200 ticks → `wait 100 fast` → `tick stop` |
| `action_pack.exfp` | **PASS 88/88** (5.7s) | `drop all / offhand / slot:9 all`; `key attack continuous` (`attack_entity`/`hurt` events) → `stop`; `key use once` + `key use interval 4` (`use_block`); nothing fires after `stop`; `mine` → `block_break`; `chat` echo |
| `control_flow.exfp` | **PASS 21/21** (4.6s) | runtime `loop` + `break/continue`, `while`, `if/elif/else`, `not`, `include flow_helper.exfp`, `fork mover { ... }` + `join`, nested `fork/join` |
| `events_packets.exfp` | **PASS 94/94** (3.4s) | `/title`/`/playsound`/`/bossbar`/chest open/`/gamemode` → semantic packet assertions & capture; `pickup`/`chat`/`join`/`leave`/`block_place` events; `spawn at ... facing ... in the_nether in creative` |
| `p1_asserts.exfp` | **PASS 102/102** (2.8s) | `assert blockstate/blocktag/redstone/item/containerempty/containercontains/container/entity` (`count/health/holding/inventory/nbt/touching`), player `assert effect/attribute/score/advancement`, `capture inv/effect:/effectamp:/attr:/score:/adv:/mspt/tps`, `assert mspt` |
| `p1_fixtures.exfp` | **PASS 123/123** (3.6s) | `fixture save/paste [at]` (chest contents + stairs state), `fixture box`, `fixture clearitems`, `fixture playerstate save|restore` (position/inventory/effect/game mode), `snapshot save/same/diff/clear`, `trigger randomtick` (sugar cane age 1/2/7)/`tiletick` (redstone torch lit false→true)/`blockevent` (`ClientboundBlockEventPacket`)/`update`/`removeentity` |
| `p1_navigation.exfp` | **PASS 76/76** (5.2s) | `goto` flat / 1-block step-up / drop, `follow` sheep, `collect` diamond and auto pickup, `lookat entity ... eyes`, `capture raycast` + `raycast` action |

Real-mod integration: `examples/iceandfire263.exfp` (put the Ice And Fire 26.3 Fabric build jar into `run/mods/`) — mod items (dragonsteel fire sword / dragonbone bow / dragonsteel pickaxe), mod blocks (sapphire ore / fire dragonforge brick) + `fixture save/paste` + `snapshot`, mining sapphire ore with a dragonsteel pickaxe (`block_break` event), spawning the multipart fire dragon and observing its NBT (`AgeTicks`/`Variant`), attacking it bare-handed (`attack_entity`/`hurt` events), and killing a hippogryph with continuous dragonsteel-sword attacks (`attack_entity`/`hurt`/`death` events); measured **PASS 105/105** (2026-12-21, with the local Ice And Fire 26.3 port fix for its multipart collision crash).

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

/efp tick [freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status]
/efp events [clear|<type>]
/efp trigger randomtick <x y z> [times] | tiletick <x y z> <blockId|auto> [delay]
            | blockevent <x y z> <blockId|auto> <eventId> <eventParam>
            | update <x y z> [block|state|light] | removeentity <selector>
/efp snapshot save <name> <x1 y1 z1> <x2 y2 z2> | list | clear <name>

/efp key <name> <tap|press|hold|down|up> <key> [times] [interval]
    key: forward/back/left/right/jump/sneak/sprint/attack/use/drop/drop_all/swap_offhand/swing
/efp key <name> <key> <once|continuous|interval <ticks>>   ActionPack: once / continuous (e.g. attack continuous) / periodic (e.g. use interval 4)
/efp stop <name>                     stop all continuous actions, keys, interval tasks, mining and item use (and cancel navigation)
/efp look <name> <yaw> <pitch> | lookat <name> <x y z> | lookat <name> entity <selector> [eyes|feet|closest]
/efp move <name> <x y z>
/efp goto <name> <x y z> [tol <d>] [timeout <ticks>] | follow <name> <selector> [distance] [timeout <ticks>]
/efp collect <name> <itemId|nearest> [radius] [timeout <ticks>]
/efp raycast <name> <x1 y1 z1> <x2 y2 z2> [none|source_only|any|water]
/efp jump <name> | wakeup <name> | packets <name> clear|status
/efp mine <name> [<x> <y> <z>] | use <name> [holdTicks] | useon <name> <x y z> [face]
/efp attack <name> [entity] | interact <name> [entity] | interactat <name> [entity] [rx ry rz]
/efp slot <name> <0-8>
/efp drop <name> [mainhand|offhand|slot:<0-40>] [all]
/efp swap|swing <name>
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

# control flow / concurrency
if var acc > 4 {
    demo_bot say big
} elif var acc = 6 {
    demo_bot say six
} else {
    demo_bot say small
}
set i 0
while var i < 3 {
    calc i ${i} + 1
}
include helper.exfp
fork worker {
    wait 10
    demo_bot key down forward
}
join worker timeout 100

# time control / events / packets
tick freeze
tick step 5
tick unfreeze
wait 100 fast
tick stop
clearevents
waituntil event pickup count >= 1 timeout 60
assert event hurt count >= 1 contains demo_bot
demo_bot assert title Victory!
demo_bot assert sound ui.button.click
demo_bot assert packet ClientboundGameEventPacket count >= 1
capture evn event attack_entity count
capture ttl demo_bot title

# P1: GameTest-style assertions / capture / fixtures / triggers / snapshots / navigation
assert blockstate 4 200 4 facing=east half=bottom
assert blocktag 5 200 5 mineable/pickaxe
assert redstone 2 200 4 west = 15
assert item minecraft:diamond count = 3 near 4.5 200 4.5 3
assert containerempty 4 200 2
assert containercontains 4 200 2 minecraft:apple count = 5
assert entity @e[tag=boss,limit=1] holding minecraft:iron_sword
assert entity @e[tag=boss,limit=1] nbt Health >= 8
assert entity @e[tag=boss,limit=1] touching 5 200 2
demo_bot assert effect minecraft:speed amp = 1 duration >= 100
demo_bot assert attribute minecraft:movement_speed > 0.05
demo_bot assert score efp_test = 42
demo_bot assert advancement minecraft:story/root
assert mspt < 500
capture inv0 demo_bot inv
assert var inv0 contains minecraft:apple x5
capture rc raycast 4.5 201.5 2.5 4.5 198.5 2.5
assert var rc minecraft:stone@4,199,2/up
capture ms mspt
capture tp tps
demo_bot fixture save tpl1 4 200 4 5 200 5
demo_bot fixture paste tpl1 at 0 203 0
demo_bot fixture box 3 203 3 5 205 5
demo_bot fixture clearitems 32
demo_bot fixture playerstate save ps0
demo_bot fixture playerstate restore ps0
snapshot save snap1 0 203 0 1 203 1
demo_bot assert snapshot snap1 diff 1
snapshot clear snap1
demo_bot trigger randomtick 6 201 6 5
demo_bot trigger tiletick 5 200 1 auto 0
demo_bot trigger blockevent 4 200 2 auto 1 1
demo_bot trigger update 4 200 2 light
demo_bot trigger removeentity @e[tag=trash]
demo_bot goto 5.5 200 5.5 tol 0.6 timeout 160
demo_bot follow @e[tag=pet,limit=1] 1.2 timeout 120
demo_bot collect minecraft:diamond 8 timeout 120
demo_bot lookat entity @e[tag=pet,limit=1] eyes
demo_bot raycast 4.5 201.5 2.5 4.5 198.5 2.5
```

Statements:

- Global: `spawn <name> [at x y z] [facing yaw [pitch]] [in <gamemode|dimension>]`, `despawn <name>`, `wait <ticks> [fast]`, `say <text>`, `log <text>`, `stop`, `server <command...>`, `require mod <modId>` (ends the script as `SKIPPED` when absent), `assert ...`; global time/event/trigger/snapshot statements: `tick <freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status>`, `clearevents` (or `events clear`), `trigger <randomtick|tiletick|blockevent|update|removeentity> ...`, `snapshot save <name> <x1 y1 z1> <x2 y2 z2> | snapshot clear <name> | snapshot list`
- Control flow & concurrency (compiled into jumps at parse time): `if <cond> { ... } elif <cond> { ... } else { ... }`, `while <cond> { ... }`, `loop <count> [as <var>] { ... }` (runtime), `break`/`continue` (>200000 backward jumps fails), `include <file>` (parse-time, max depth 8), `fork <label> { ... }` (independent runner, variable copy — changes do not propagate back) and `join <label> [timeout <ticks>]` (branch failure fails the main script; unjoined branches stop when the main script ends); prefix `not` negates conditions
- Variables: `set <name> <value...>`, `calc <name> <expr...>`, `capture <var> ...`
  - Player capture fields: `x/y/z/yaw/pitch/health/food/xp/selectedslot/vehicle/dimension/gamemode/alive`, `slot:<itemId>`, `count:<itemId>`, `pd:<key>` (exfakeplayer's own persistent attachment), `state:<snapshotKey>`
    - P1 additions: `inv` (deterministic compact JSON, e.g. `{"selected":0,"slots":{"0":"minecraft:apple x5"}}`), `effect:<effectId>` (remaining ticks), `effectamp:<effectId>` (amplifier, -1 if absent), `attr:<attributeId>` (current value, e.g. `minecraft:movement_speed`), `score:<objective>`, `adv:<advancementId>` (`1`/`0`)
    - Client packet semantics: `title`, `subtitle`, `actionbar`, `screen` (e.g. `minecraft:generic_9x3`), `lastsound`, `lastparticle`, `lastbossbar`, `bossbar`, `pkt:<PacketSimpleName>` (count since spawn or `packets clear`)
  - Server-level capture: `capture <var> mspt` (average MSPT over the last 100 ticks), `capture <var> tps`, `capture <var> raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]` (`blockId@x,y,z/face` or `miss`)
  - Event capture: `capture <var> event <type> count`, `capture <var> event <type> last [summary|tick|<data field>]`
  - `cap:<capabilityNameContains>.<field>` — finds a Fabric Data Attachment on the player by identifier/class substring; reads a Java getter/field, or, when the value is a `CompoundTag`, navigates an NBT path (dots + `[n]`). Example: `capture jj xiu_bot cap:yvanchuxiuzhen:persistent_data.player_data.jingjie`
  - World observation: `capture <var> e:<selector> health|type|name|x|y|z|alive|effect:<id>|effectamp:<id>`, `capture <var> block <x> <y> <z> <nbtPath>` (block entity `saveWithFullMetadata`, e.g. `BrewTime`, `Items[0].id`), `capture <var> container <x> <y> <z> <slot>`
  - Substitution: `${name}`, `${tick}`, `${rand:min:max}`
- Assertions:
  - `assert var <name> [op] <value>` (numeric when both sides parse, otherwise case-insensitive string) and `assert var <name> contains <text...>`
  - `assert block <x> <y> <z> <blockId>`; `assert blockstate <x> <y> <z> <prop=value> [prop=value ...]`; `assert blocktag <x> <y> <z> <blockTagId>`; `assert blocknbt <x> <y> <z> <nbtPath> [op] <value>`
  - `assert redstone <x> <y> <z> [<direction>] <op> <power>` (best neighbour signal, or the given direction only)
  - `assert item <itemId|*> count <op> <n> [near <x> <y> <z> [radius]]` / `exists|notexists`
  - `assert container <x> <y> <z> <slot> <itemId|empty>`; `assert containerempty <x> <y> <z>`; `assert containercontains <x> <y> <z> <itemId> [count <op> <n>]`
  - `assert entity <selector> exists|notexists|count <op> <n>|health <op> <value>|effect <effectId> <op> <ticks>|holding <itemId|offhand:<itemId>>|inventory <itemId> [minCount]|nbt <nbtPath> [<op>] <value>|touching <x> <y> <z>` (`inventory` supports players and `InventoryCarrier` mobs)
  - `assert snapshot <name> [same|diff <n>]`; `assert mspt <op> <value>`; `assert event <type> [count <op> <n>] [contains <text...>]`
  - world/server-only assertions may be written top-level or with a `<bot> assert ...` prefix; plugin assertions `assert <pluginAssertName> ...`
  - event types: `join`, `leave`, `respawn`, `dimension`, `hurt`, `death`, `block_break`, `block_place`, `use_block`, `use_item`, `interact_entity`, `interact_entity_at`, `attack_entity`, `pickup`, `container_open`, `container_close`, `chat`, `advancement`, `trade`, `sleep` (ring of 1024 entries + per-type counters, cleared by `clearevents`)
- Player assertions (`<name> assert ...`): `alive|dead|held <item>|inv <item> [minCount]|slot <i> <item>|menuslot <i> <item>|cursor <empty|itemId>|menu <name>|health <op> <value>|pos <x> <y> <z> [tol]|block <x y z> <id>|cap <nameContains>|chat <text...>|riding|notriding|title|subtitle|actionbar <text...>|screen <idContains>|sound <idContains> [count <op> <n>]|particle <idContains> [count <op> <n>]|bossbar <nameContains>|packet <PacketSimpleName> [count <op> <n>]|effect <effectId> [amp <op> <n>] [duration <op> <n>]|attribute <attributeId> <op> <value>|score <objective> <op> <value>|advancement <advancementId>`
- Loops: `loop <count> [as <var>] { ... }`
- Test state control: ActionPack `key <key> once|continuous|interval <ticks>`, `stop`, `drop [mainhand|offhand|slot:<0-40>] [all]`, `jump`, `wakeup`, `packets clear|status`; navigation `goto <x y z> [tol <d>] [timeout <ticks>]`, `follow <selector> [distance] [timeout <ticks>]`, `collect <itemId|nearest|any|*> [radius] [timeout <ticks>]`, `lookat entity <selector> [eyes|feet|closest]`, `trigger <...>`, `raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]`; `useair [times]`, `sneak <on|off|toggle>`, `pdset <key> <value>` / `pdget <key>`, `blockdata merge <x y z> <snbt>`, `containerset <x> <y> <z> <slot> <item> [count] [snbt]`, `cooldown clear [itemId|all]`; `fixture platform|arena|player|playerdata`, `fixture save <name> <x1 y1 z1> <x2 y2 z2>`, `fixture paste <name> [at <x y z>]`, `fixture box <x1 y1 z1> <x2 y2 z2> [blockId]`, `fixture clearitems [radius]`, `fixture playerstate save|restore <name>`; `cleanup entities tag:|type:|@e[...]`, `cleanup blocks ...` (max 32768), `random seed|next`, `net delay|reorder|clear|status`, `disconnect` / `reconnect`, `render ...`
- Conditional wait: `waituntil <condition...> [timeout <ticks>]` (default 600 ticks), reuses `var`/`block`/`blockstate`/`blocknbt`/`redstone`/`item`/`container`/`containerempty`/`containercontains`/`entity`/`event`/`chat`/`chatnot`/`snapshot`/`mspt` and player assertions, with optional `not` prefix
- Failure policy: stop on first failure by default; `continue` keeps going.

Notes:

- `blockdata merge` only affects keys the block entity's `loadAdditional` actually reads (e.g. `BrewTime` on `minecraft:brewing_stand`, `lit_time_remaining` on furnaces); arbitrary draft keys are not persisted by vanilla block entities.
- `assert chat` is player-scoped (`<player> assert chat <text>`) and checks the chat received by that fake player's simulated client.

---

## Structured results & CI

- `results/<runId>.json` / `.xml` (JUnit) / `.log`; machine-readable launch ack: `efp script run <file> --json [continue]`.
- Sequential runner: `node _test/run_suite.cjs smoke263.exfp full263.exfp` (env `RCON_HOST / RCON_PORT` default 25575 — use 25590 for the 26.3 test server / `RCON_PASS / EFP_SUITE_TIMEOUT`). `_test/run_regression.sh` wraps copying + running the 7 bundled scripts; `_test/run_feature_pack.sh` runs the 7 P0+P1 feature scripts.

Examples: `examples/features/` (P0: `tick_control.exfp`, `action_pack.exfp`, `control_flow.exfp` + `flow_helper.exfp`, `events_packets.exfp`; P1: `p1_asserts.exfp`, `p1_fixtures.exfp`, `p1_navigation.exfp`).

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
12. **Tick time control (Mixin)**: `MinecraftServerTickMixin` only injects two places — `tickChildren(BooleanSupplier)` HEAD (cancels when frozen with no step budget, so world/entities/block entities stop ticking while `ServerTickEvents`, scripts and commands keep running; `START_SERVER_TICK` calls `TickControl.beginTick()` to record whether this tick drives fake players, and frozen ticks skip `FakePlayerManager.tickPre/tickPost`) and `waitUntilNextTick()` HEAD (26.3 scheduling fields are nanos `nextTickTimeNanos / delayedTasksMaxNextTickTimeNanos`: sprint sets `delayedTasksMaxNextTickTimeNanos = Long.MAX_VALUE` and pulls `nextTickTimeNanos` back to now; custom rates advance a self-maintained deadline by `1000/rate` ms and rewrite both fields; leaving sprint/returning to 20 TPS aligns the schedule once; `Util.getNanos()` comes from `net.minecraft.util.Util`). Mixin config is `exfakeplayer.mixins.json` in the resource root (`compatibilityLevel: JAVA_25`, no refmap), registered under `"mixins"` in `fabric.mod.json`.
13. **Server event log (Fabric API + custom Mixin hooks)**: Fabric API callbacks are subscribed with lambdas in `ServerEventLogger.register()`: `ServerPlayerEvents.JOIN/LEAVE/AFTER_RESPAWN`, `ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL`, `ServerLivingEntityEvents.AFTER_DAMAGE/AFTER_DEATH`, `PlayerBlockBreakEvents.AFTER`, `UseBlockCallback`, `UseItemCallback`, `UseEntityCallback` (`interact_entity_at` when an `EntityHitResult` is present, otherwise `interact_entity`), `AttackEntityCallback`, `ServerMessageEvents.CHAT_MESSAGE` (`message.signedContent()`), `EntitySleepEvents.START_SLEEPING`. Events Fabric does not provide are covered by five small Mixin hooks: `PlayerAdvancementsMixin` (`award` returns true → advancement), `ItemEntityPickupMixin` (`playerTouch` return: entity discarded or stack reduced → pickup; 26.3 restores the emptied stack's count after pickup, so `isRemoved()` is used), `ServerPlayerContainerMixin` (`openMenu` non-empty → container_open, `doCloseContainer` HEAD → container_close), `BlockItemPlaceMixin` (`BlockItem#place` consumesAction → read the clicked block state → block_place), `MerchantResultSlotMixin` (`onTake` → trade). `EventLog.record` uses `currentServer` set by `ExFakePlayerMod` on `SERVER_STARTING` (Fabric has no global ServerLifecycleHooks).
14. **Simulated client packet semantics**: `SimulatedClient` splits `ClientboundBundlePacket` and counts each packet, then parses `ClientboundSetTitleTextPacket`/`SetSubtitleTextPacket`/`SetActionBarTextPacket` (record accessor `text()`)/`ClientboundClearTitlesPacket`/`ClientboundSoundPacket` (`getSound()` Holder → `unwrapKey().map(k -> k.identifier())`)/`ClientboundLevelParticlesPacket` (`particle().getType()` → `BuiltInRegistries.PARTICLE_TYPE`)/`ClientboundBossEventPacket` (`dispatch(Handler)`)/`ClientboundOpenScreenPacket` (`BuiltInRegistries.MENU` id, e.g. `minecraft:generic_9x3`)/`ClientboundGameEventPacket` into `packetNotes` (last 256) plus `latestTitle/...` caches; `packets clear` resets counts and caches.
15. **Script control flow**: `ScriptParser` now does "lines → AST → flat ops with jump targets": `if/elif/else`, `while`, runtime `loop`, `break/continue` compile to `JUMP`/`JUMP_IF_FALSE` (condition tokens in `ScriptOp.cond`, evaluated at runtime reusing `waituntil` with `not` support; >200000 backward jumps fails as an infinite loop); `include` expands at parse time (max depth 8, cyclic include errors); `fork <label>` creates an independent `ScriptRunner` in `ScriptManager.startFork` (own runId/result file/variable copy, shared `branches` map for nested forks), `join` polls the branch and propagates failure, and the main script's `finish` stops branches that were never joined; `}` sharing a line with `elif`/`else` is split during lexing.
16. **ActionPack & selectors**: `KeySimulator` adds `once` (use = crosshair right-click `useRaycast`, attack = crosshair `attackRaycast`), `continuous` (attack every 5 ticks, use stays held), `interval <ticks>` (first run immediately, then periodic) and `stopAll` (releases keys, cancels hold/press/interval/combo tasks, `abortActiveMine`, `endUse`, and cancels navigation); `PlayerActions.drop(target, all)` sends real `ServerboundPlayerActionPacket` (DROP_ITEM/DROP_ALL_ITEMS) for the main hand, splits the inventory stack for offhand (container slot 40)/`slot:N` and spawns an `ItemEntity` (40-tick pickupDelay, thrower, tossed along the view direction); `jump` calls `player.jump()` when grounded, `wakeup` calls `stopSleeping`. Selectors are parsed with `EntitySelectorParser(reader, true)` + `player.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER)` (26.3 permissions use `PermissionSet`; `withPermission(int)` is gone).
17. **P1 assertion/observation library**: `ScriptRunner` adds `TRIGGER`/`SNAPSHOT` ops and assertions: block states validate via `Property#getName` + `state.getValue(prop)` with available values on failure; block tags via `TagKey.create(Registries.BLOCK, ...)` + `BlockState#is`; redstone via `getBestNeighborSignal` / `getSignal(pos.relative(dir), dir)`; items counted on `ItemEntity`s; containers via `Container`; entity assertions use `EntitySelectorParser` + `CommandSourceStack` (fake-player source elevated with `LevelBasedPermissionSet.GAMEMASTER`) and save entities with `TagValueOutput` before reading NBT paths; `touching` intersects the block collision shape with the entity `AABB`; player effect/attribute/score/advancement use 26.3 APIs: `BuiltInRegistries.MOB_EFFECT` + `wrapAsHolder` + `MobEffectInstance`, `BuiltInRegistries.ATTRIBUTE.containsKey/getValue/wrapAsHolder` + `AttributeInstance#getValue` (ids lost the `generic.` prefix, e.g. `minecraft:movement_speed`), `Scoreboard#getOrCreatePlayerScore(ScoreHolder.forNameOnly(name), objective).get()`, `ServerAdvancementManager#get(Identifier)` → `AdvancementHolder` + `PlayerAdvancements#getOrStartProgress(holder).isDone()`. World-only assertions under `<bot> assert ...` are delegated to the server implementation by `isServerOnlyAssert`. Capture adds `inv` (deterministic JSON in container slot order), `effect:`/`effectamp:`/`attr:`/`score:`/`adv:`, `raycast` (`Level#clip(ClipContext)`), `mspt`/`tps` (mean over non-zero `getTickTimesNanos()` samples) and `e:<sel> nbt <path>`.
18. **Fixtures, deterministic triggers & snapshots**: `RegionTemplates` stores `BlockState[]` + `BlockEntity#saveWithFullMetadata(level.registryAccess())`; paste calls `level.setBlock(pos, state, Block.UPDATE_CLIENTS)` then `BlockEntity#loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), copy))` (x/y/z rewritten) to restore container contents; `SnapshotStore` compares states and block entity NBT (`Objects.equals`) per position and reports diff counts with ≤8 samples; `FixtureActions` adds `box` (`setBlockAndUpdate` shell), `clearitems`, `playerstate` (`saveWithoutId(TagValueOutput)` / `TagValueInput.create(...)` + explicit `GameType.byId(saved.getIntOr("playerGameType", -1))` and `setGameMode`, re-sent `ClientboundSetHeldSlotPacket`, `inventoryMenu/containerMenu.broadcastChanges()`); `WorldTriggers` calls `BlockState#randomTick` directly (re-reading the current state each iteration), `Level#scheduleTick`, `Level#blockEvent` (processed next tick by `ServerLevel`; broadcasts `ClientboundBlockEventPacket` when `triggerEvent` returns true), `updateNeighborsAt`/`updateNeighbourForOutputSignal`/`LightEngine#checkBlock`, `Entity#discard` (skipping players); templates/snapshots/player states live in per-server `IdentityHashMap`s cleared on `SERVER_STOPPED`.
19. **Server-side pathfinding**: `Navigation` runs 4-direction A* on foot-level block cells (standable = feet+head cells passable and not liquid/fire/cactus/powder snow + full collision block below with `maxY ≥ 1` and not magma/campfire; flat cost 1, 1-block step-up cost 2, 1-3 block drop cost 1+0.5×drop; capped at 8000 expansions and a ±6 height window). Every tick after `keys.tickPre()` and before `player.doTick()`, `tickNavigation` writes `zza=1` and target rotation `yRot/xRot/yHeadRot/yBodyRot`, setting `jumping` when the target is above the feet or stuck for 20 ticks; a waypoint is reached within 0.35 horizontal radius and |dy| ≤ 0.85; stuck for 80 ticks / timeout / no path fails; `follow` replans every 10 ticks, `collect` waits in place within 1.15 blocks to pick items up (40-tick timeout); `stop` cancels navigation with CANCELLED, player removal/server stop cancels silently (`cancelSilently`).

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
- **Tick time control** uses Mixin (`MinecraftServerTickMixin`) with the same semantics as 1.21.1 NeoForge; note 26.3 vanilla pauses the server tick after 60 s with no players online (`pause-when-empty-seconds`), so the bundled test server sets it to `0`.
- **Event log**: Fabric has no NeoForge event bus: `ServerEventLogger.register()` uses Fabric API callbacks, and advancement/pickup/container open-close/block place/trade are covered by extra Mixin hooks; all 1.21.1 event types including `trade` and `sleep` are supported.
- **26.3 API differences**: `ResourceLocation` → `Identifier` (`ResourceKey#identifier()`); entity/player saving uses `TagValueOutput`/`TagValueInput`; `Player` no longer has `drop(ItemStack, boolean)` (non-main-hand drops spawn an `ItemEntity` directly); selector elevation uses `PermissionSet` (`LevelBasedPermissionSet.GAMEMASTER`); attribute ids lost the `generic.` prefix (e.g. `minecraft:movement_speed`); iterating block state properties uses `getProperties()`/`getValue(prop)`.
- **Entity NBT differences (for test scripts)**: 26.3 mob equipment is `equipment:{mainhand:{id:"...",count:1}}` (`HandItems`/`ArmorItems` are gone); villager `Inventory` is a plain item list (e.g. `Inventory:[{id:"minecraft:emerald",count:7}]`, no `Slot` wrapper).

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
- Navigation assumes full-block collision terrain: water/lava/fire/cactus/powder snow/magma/campfire are impassable; slabs/stairs/doors/fence gates/ladders/boats are not recognized (fails after being stuck for 80 ticks); a bot can run only one navigation task at a time (call `stop` or wait before another `goto/follow/collect`); navigation overwrites `zza/yaw/jumping` every tick and conflicts with `key` movement from the same script or a fork branch; `collect` waits 40 ticks for items still on pickup delay and then fails.
- `fixture save/paste` templates, `snapshot` snapshots and `fixture playerstate` data live in memory only (per server instance, cleared on restart) with a 262144-block (64³) volume cap; snapshot comparison uses full block entity NBT, so still-changing containers/hoppers show up as diffs.
- `fixture playerstate restore` restores player NBT via `TagValueInput` and explicitly re-applies the game mode (vanilla only reads `playerGameType` during login); it does not restore a menu opened on the client side and does not reset capability/cooldown caches.
- `trigger randomtick` calls `BlockState#randomTick` once directly (ignores `randomTickSpeed`); `trigger blockevent` relies on the world processing the block event next tick while the block is still there; `trigger tiletick` only schedules a block tick; `trigger removeentity` calls `discard` directly without death/drop processing.
- Tick time control depends on `exfakeplayer.mixins.json` (registered via `"mixins"` in `fabric.mod.json`) and `MinecraftServer`'s `tickChildren`/`waitUntilNextTick`/`nextTickTimeNanos`/`delayedTasksMaxNextTickTimeNanos`; if a future version renames these or changes scheduling, update `MinecraftServerTickMixin` and the event hook mixins.
- The 26.3 test server must keep `pause-when-empty-seconds=0` (or always have a player/fake player online); otherwise the server pauses its tick after 60 s and scripts/`wait` stop advancing.
- The 1.21.1 `examples/features/` scripts were adapted for 26.3: attribute ids use `minecraft:movement_speed`; mob equipment uses `equipment` NBT and villager inventory a plain `Inventory` list; the test area is 161..174 / y=74+ (normal world + platform).

---

## Layout

```
26.3exfakeplayer/
├─ build.gradle / gradle.properties / settings.gradle   Loom 1.17.21 + Gradle 9.5.1 wrapper + Java 25 toolchain
├─ src/main/java/com/lisheng/exfakeplayer/
│  ├─ ExFakePlayerMod.java            main entrypoint (ModInitializer: network/commands/events/plugins/TickControl hookup)
│  ├─ mixin/                          MinecraftServerTickMixin (tick control) + event hook mixins (advancement/pickup/container/place/trade)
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
│  │  ├─ tick/TickControl             tick state machine and mixin hook entry (freeze/step/rate/sprint/stop/status)
│  │  ├─ event/                       EventLog + ServerEventLogger (Fabric callbacks + mixin record helpers)
│  │  ├─ action/                      keys(ActionPack)/actions/mining/GUI/vehicles/fixtures/scheduler/random/raycasts/RegionTemplates/WorldTriggers/SpawnOptions/Navigation
│  │  ├─ dump/DumpService             identity/NBT/attachments/memory dump (CapabilityAccess reflects attachment registry)
│  │  ├─ plugin/PluginManager         test plugin registry (ServiceLoader + event)
│  │  └─ script/                      DSL parser(AST/jumps/include/fork)/runner/manager + SnapshotStore region snapshots
│  └─ util/                           file & text helpers
├─ src/main/resources/
│  ├─ fabric.mod.json                 mod metadata (version ${version} expanded; "mixins": ["exfakeplayer.mixins.json"])
│  └─ exfakeplayer.mixins.json        Mixin config (tick control + event hooks)
├─ src/client/java/com/lisheng/exfakeplayer/client/
│  ├─ ExFakePlayerClient.java         client entrypoint (ClientModInitializer)
│  ├─ ClientSetup.java                /efpclient commands, auto-join/automation, remote request receiver, async job queue
│  ├─ ViewRenderer.java               26.3 off-screen multi-view rendering (SubmitNodeStorage/FeatureRenderDispatcher + async readback)
│  ├─ CompareRenderer.java            visual regression: baseline record / pixel diff / diff.png
│  ├─ ObjExporter.java                PlayerModel -> OBJ+MTL+skin.png
├─ examples/                          smoke263 / full263 / net_fault263 / lang263 / fixture263 / yvanchu263 / skip263 / render263; features/ (P0+P1 feature scripts); visual/vis_pass + vis_fail_demo
├─ _test/                             rcon.cjs / run_suite.cjs / run_regression.sh / run_feature_pack.sh / run_render_flow.sh
└─ run/                               test server working dir (eula/server.properties/config/mods/yvanchuxiuzhen-0.1.0.jar; world & logs generated locally)
```
