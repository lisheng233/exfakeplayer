# Ex Fake Player

**English** | [简体中文](README_zh.md)

A real fake-player testing framework for **Minecraft 1.12.2 / Forge (14.23.5.2860)** dev environments. Spawn real `EntityPlayerMP` bots, drive them with human-like input (keys, GUIs, mining, vehicles), inspect their state (NBT, inventory, persistent data, JVM memory), and script everything.

Package: `com.lisheng.exfakeplayer` · Mod ID: `exfakeplayer` · Version: `1.12.2-0.3.0`

Every fake player is a **real `EntityPlayerMP`** joined through `PlayerList#initializeConnectionToPlayer` with a real `NetHandlerPlayServer` and a custom `SimulatedNetworkManager` (`extends NetworkManager`). It sits in the server player list, fires login/logout flows, has playerdata persistence, and is indistinguishable from a human player to other mods. All actions go through the real packet handling chain (`NetHandlerPlayServer#process*`).

---

## What you get

| Capability | Details |
| --- | --- |
| Real players, one or many | Real `EntityPlayerMP` + `NetHandlerPlayServer` + `SimulatedNetworkManager`; `/efp spawn` creates any number of bots |
| Key simulation | `key tap/press/hold/down/up` with duration/repeat/interval; movement keys write `moveForward/moveStrafing` and drive server physics, action keys inject real `CPacket*`s |
| Vanilla GUI automation | `CPacketClickWindow` → `Container#slotClick`: left/right/shift/double/drop/dropall/middle, `find:<item>`, `-999` (click outside), drag (QUICK_CRAFT); plus menu buttons, anvil rename, book & quill, sign, beacon, villager trade |
| Creative inventory | `CPacketCreativeInventoryAction`: `creativegive` / `creativeset` (slots 1-45, SNBT supported) |
| Vehicles | `ride` (entity interact), `dismount` (sneak), `vehiclemove` (`CPacketVehicleMove`), `paddle` (`CPacketSteerBoat`) |
| Block breaking | Full flow: `CPacketPlayerDigging` START → progress accumulated by `getPlayerRelativeBlockHardness` → STOP/ABORT |
| Block & entity interaction | `useon`, `use` (crosshair / hold item), `useair`, `interact`, `interactat`, `attack` |
| Death & respawn | `kill` → `respawn` via `PlayerList#recreatePlayerEntity` |
| Rendering & export | Server scripts/commands can ask a connected real client (via a custom `SimpleNetworkWrapper` channel) to off-screen render PNG views / export OBJ and send results back (**client code compiles but was not runtime-verified in this environment**, see "Known limitations") |
| dump | `/efp dump <name> full/nbt/mem/state/history/cap` as JSON (+SNBT) plus JVM memory and client stats |
| Scripting | Line-based DSL (`<serverDir>/exfakeplayer/scripts/*.exfp`), `/efp script run`, variables/loops/conditionals/fork-join/waits/assertions/events/capture |
| Tick time control | Forge coremod (`IFMLLoadingPlugin` + ASM `IClassTransformer`, no Mixin) rewriting `MinecraftServer`: `freeze/unfreeze/step <n>/rate <tps>/sprint/unsprint/stop/status` — freeze the world (scripts keep running), step tick by tick, change TPS, wait-free sprint; script `wait <n> fast` |
| ActionPack continuous actions | `key <key> once|continuous|interval <ticks>` (e.g. `key attack continuous`, `key use interval 4`); `stop` halts every continuous action/key/mining/use (and cancels navigation); `drop [mainhand|offhand|slot:<0-40>] [all]`; `jump` / `wakeup` |
| Server event log | Forge event listeners write a ring log: join/leave/respawn/dimension/hurt/death/block_break/block_place/use_block/use_item/interact_entity/interact_entity_at/attack_entity/pickup/container_open/close/chat/advancement/sleep; script `clearevents` / `waituntil event` / `assert event ... [count] [contains]` / `capture ... event <type> count\|last [field]`; command `/efp events` |
| Simulated client packet assertions | Semantic log of title/subtitle/actionbar/sound/particle/screen/game_event plus per-packet-type counts; `/playsound` arrives as `SPacketCustomSound`, `screen` is the `SPacketOpenWindow` `inventoryType` (e.g. `minecraft:chest`); there are no bossbar packets in 1.12.2; script `bot assert title\|subtitle\|actionbar\|screen\|sound\|particle\|packet ...`, `capture ... title\|lastsound\|pkt:<Packet>`, `bot packets clear\|status` |
| Script control flow & concurrency | `if/elif/else`, `while`, `break/continue` (runtime `loop`), `include`, `fork <label> { }` / `join <label> [timeout N]`; `spawn` supports `at / facing / in <gamemode\|dimension>` |
| Assertion/observation library (GameTest style) | `assert blockstate`, `redstone [dir]`, `item <id\|*> count\|exists\|notexists [near ...]`, `containerempty` / `containercontains`, `entity <sel> count\|health\|holding\|inventory\|nbt\|touching`, `snapshot <name> [same\|diff <n>]`, `mspt`; player `assert effect/attribute/score/advancement`; `capture inv/effect:/effectamp:/attr:/score:/adv:/raycast/mspt/tps`, `e:<sel> nbt <path>`; `assert var <name> contains <text...>` (`blocktag`/`bossbar` are explicitly unsupported in 1.12.2) |
| Fixtures & deterministic triggers | `fixture save/paste [at]` (block states + TileEntity NBT templates), `fixture box`, `fixture clearitems`, `fixture playerstate save\|restore`; `trigger randomtick\|tiletick\|blockevent\|update\|removeentity`; `snapshot save/clear/list`; commands `/efp trigger`, `/efp snapshot` |
| Server-side pathfinding | `goto` (A*: flat walk / 1-block step-up / drop ≤3), `follow`, `collect`, `lookat entity [eyes\|feet\|closest]`, `raycast`; writes `moveForward/yaw` per tick and calls `jump()` directly so vanilla server physics moves the bot; `stop` cancels navigation |

---

## Requirements & build

- **JDK 8**, Gradle 4.9 (wrapper included), ForgeGradle 3.0.197, MCP snapshot `20171003-1.12`, Forge `14.23.5.2860`

```bash
cd 1.12.2exfakeplayer

# Build (works offline: delisted 1.12.2 libraries are mirrored in local-repo/)
JAVA_HOME=D:/jdk8 ./gradlew build --offline -Dnet.minecraftforge.gradle.test_certs=false
# -> build/libs/exfakeplayer-1.12.2-0.3.0.jar (reobf'd, drop into server mods/)

# Dev runs (optional)
JAVA_HOME=D:/jdk8 ./gradlew runServer --offline -Dnet.minecraftforge.gradle.test_certs=false
JAVA_HOME=D:/jdk8 ./gradlew runClient --offline -Dnet.minecraftforge.gradle.test_certs=false
```

Notes:

- `JAVA_HOME` must point at JDK 8; Gradle 4.9 cannot run on newer JDKs.
- 1.12.2 artifacts must pass through `reobfJar` (MCP names → SRG names); `build.gradle` wires `jar.finalizedBy('reobfJar')`. After rebuilding, copy the new jar into `server/mods/` (same sha256 as `build/libs/`).
- Tick time control does not use Mixin; it is a Forge coremod under `src/main/java/com/lisheng/exfakeplayer/asm/` (`ExFakePlayerCorePlugin` + `MinecraftServerTransformer`), registered via the jar MANIFEST (`FMLCorePlugin` / `FMLCorePluginContainsFMLMod: true`); dev `runs` set `fml.coreMods.load` in `build.gradle`.
- `local-repo/` mirrors 1.12.2 libraries that were delisted from official repositories (scala-xml, lwjgl 2.x, launchwrapper, …) plus the 1.12.2 client pom/classifiers. The `buildscript` block uses aliyun + cleanroommc mirrors; the project `repositories` only use `local-repo/` and aliyun (third-party mirrors answer 502 for FG's mapped artifacts). `local-repo/` and `server/` (offline dependency mirror and local test server) are not tracked by git.
- `runClient` accepts client automation env vars (see "Remote render loop"): `EFP_CLIENT_AUTOJOIN=1`, `EFP_CLIENT_TEST_PLAYER=<name>`, `EFP_CLIENT_TARGET="host:port"` (default `127.0.0.1:25565`).

### Dedicated test server (`server/`)

`server/` is a ready-to-run 1.12.2 Forge server:

- Port `9942`, `online-mode=false`, `enable-rcon=true`, `rcon.port=25579`, `rcon.password=efptest`, `max-tick-time=-1`, `level-type=FLAT`.
- `server/mods/`: `exfakeplayer-1.12.2-0.3.0.jar`, `原初修真-1.12.2.jar`, `yvanchuaddon-3.0-pre1-merged.jar` (`_daofa-1.0.0.jar.disabled` is not loaded).
- Start it with stdin redirected to `/dev/null` (never keep it alive with `tail -f /dev/null | java ...`, or orphan `tail` processes will pile up after shutdown):

```bash
cd server
"D:/jdk8/bin/java.exe" -Xmx2G -jar forge-1.12.2-14.23.5.2860.jar nogui < /dev/null
```

- Stop:

```bash
RCON_PORT=25579 node _test/rcon.cjs "stop"
```

### Feature pack regression (P0: tick control / ActionPack / control flow / events & packets; P1: assertions / fixtures & triggers / navigation)

With the server up:

```bash
_test/run_feature_pack.sh
# copies examples/features/*.exfp into server/exfakeplayer/scripts/ and runs them sequentially:
#   P0: tick_control / action_pack / control_flow / events_packets
#   P1: p1_asserts / p1_fixtures / p1_navigation
# env: RCON_PORT (default 25579), EFP_SERVER_DIR (default server)
```

Measured (`1.12.2-0.3.0`, 2026-12-21, dedicated 1.12.2 production server + RCON 25579; two consecutive runs gave identical results):

| Script | Result | Coverage |
| --- | --- | --- |
| `tick_control.exfp` | **PASS 39/39** (17.2s) | `tick freeze` (bot moves 0 blocks in 10 ticks) → `tick step 5` (>0.3 block) → `tick rate 10/20` → `tick sprint` 200 ticks → `wait 100 fast` → `tick stop` |
| `action_pack.exfp` | **PASS 208/208** (5.8s) | `drop all / offhand / slot:9 all`; `key attack continuous` (`attack_entity`/`hurt` events) → `stop`; `key use once` + `key use interval 4` (`use_block`); nothing fires after `stop`; `mine` → `block_break`; `chat` echo |
| `control_flow.exfp` | **PASS 48/48** (4.6s) | runtime `loop` + `break/continue`, `while`, `if/elif/else`, `not`, `include flow_helper.exfp`, `fork mover { ... }` + `join`, nested `fork/join` |
| `events_packets.exfp` | **PASS 216/216** (3.3s) | `/title`/`/playsound`/chest open (`SPacketOpenWindow`)/`/gamemode` → semantic packet assertions & capture; `pickup`/`chat`/`join`/`leave`/`block_place` events; `spawn at ... facing ... in the_nether in creative` |
| `p1_asserts.exfp` | **PASS 226/226** (2.8s) | `assert blockstate/redstone/item/containerempty/containercontains/container/entity` (`count/health/holding/inventory/nbt/touching`), player `assert effect/attribute/score/advancement`, `capture inv/effect:/effectamp:/attr:/score:/adv:/mspt/tps`, `assert mspt` |
| `p1_fixtures.exfp` | **PASS 248/248** (3.6s) | `fixture save/paste [at]` (chest contents + stairs state), `fixture box`, `fixture clearitems`, `fixture playerstate save\|restore` (position/inventory/effect/game mode), `snapshot save/same/diff/clear`, `trigger randomtick` (sugar cane age 1/2/7)/`tiletick` (unlit redstone torch)/`blockevent` (`SPacketBlockAction`)/`update`/`removeentity` |
| `p1_navigation.exfp` | **PASS 200/200** (5.2s) | `goto` flat / 1-block step-up / drop, `follow` sheep, `collect` diamond and auto pickup, `lookat entity ... eyes`, `capture raycast` + `raycast` action |

Same-round baseline regression (`_test/run_regression.sh`): `smoke112.exfp` 16/16, `full112.exfp` 51/51, `lang112.exfp` 32/32, `skip112.exfp` SKIPPED (as expected).

### One-command regression

With the server up:

```bash
_test/run_regression.sh
# copies examples/*.exfp into server/exfakeplayer/scripts/ and runs them sequentially;
# server dir defaults to server (override with EFP_SERVER_DIR), RCON_PORT defaults to 25579
```

Measured results (`1.12.2-0.3.0`, 2026-12-21, dedicated 1.12.2 server; each run writes `results/<runId>.json/.log/.xml` and `suite_<ts>.json`):

| Script | Result | Coverage |
| --- | --- | --- |
| `smoke112.exfp` | **PASS 16/16** | spawn / teleport / creative slot / persistent data / container set+capture / block & health observation / dump |
| `full112.exfp` | **PASS 51/51** | look+hold forward / jump+sneak / real mining / chest: containerset + blockdata merge + openblock + menuslot + shift click + close / summon + attack + potion effect / random control / net fault injection / fixture + cleanup / reconnect keeps inventory |
| `lang112.exfp` | **PASS 32/32** | `require mod`, `set/calc/loop`, chat assertion, op, dump (history/nbt/full), kill → dead → respawn → alive |
| `skip112.exfp` | **SKIPPED** | `require mod mod_that_does_not_exist` ends the script as SKIPPED (not a failure) |

---

## Commands (`/exfakeplayer`, alias `/efp`)

All commands require permission level 2. 1.12.2 uses a flat command tree:

```
/efp spawn <name> [x y z]            spawn at position (default: command source; console: world spawn)
/efp remove <name> | list | info <name>

/efp tick [freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status]
                                     time control: freeze world (scripts keep running) / step / change TPS (1-10000) / wait-free sprint / reset all
/efp events [clear|<type>]           inspect / clear the server event log and counts
/efp trigger randomtick <x y z> [times] | tiletick <x y z> <blockId|auto> [delay]
            | blockevent <x y z> <blockId|auto> <eventId> <eventParam>
            | update <x y z> [block|state|light] | removeentity <selector>
                                     deterministic world triggers: immediate random tick / schedule block tick / fire block event / emit update / remove non-player entity
/efp snapshot save <name> <x1 y1 z1> <x2 y2 z2> | list | clear <name>
                                     region block-state + TileEntity NBT snapshot (in memory, cleared on restart; max 262144 blocks)

/efp run <target> <action ...>       generic action channel (same syntax as scripts)
/efp <action> <target> <args...>     call an action directly, e.g. /efp move bot1 10 65 10
                                     (off-thread callers such as RCON are queued onto the server thread automatically)

/efp key <name> <tap|press|hold|down|up> <key> [times] [interval]
    key: forward/back/left/right/jump/sneak/sprint/attack/use/drop/drop_all/swap_offhand/swing/inventory
         (aliases w/s/a/d/space/shift/ctrl/q/f/e/left_click/right_click)
/efp key <name> <key> <once|continuous|interval <ticks>>   ActionPack style: once / continuous (e.g. attack continuous) / periodic (e.g. use interval 4)
/efp stop <name>                     stop all continuous actions, keys, interval tasks, mining and item use (and cancel navigation)
/efp look <name> <yaw> <pitch>
/efp lookat <name> <x y z> | lookat <name> entity <selector> [eyes|feet|closest]
/efp move|teleport <name> <x y z>    teleport
/efp goto <name> <x y z> [tol <d>] [timeout <ticks>]        A* pathfind to coordinates
/efp follow <name> <selector> [distance] [timeout <ticks>]   follow an entity
/efp collect <name> <itemId|nearest> [radius] [timeout <ticks>]  walk to the nearest item and pick it up
/efp raycast <name> <x1 y1 z1> <x2 y2 z2> [none|source_only|any|water]
/efp jump <name> | wakeup <name>
/efp packets <name> clear|status
/efp mine <name> [x y z]             full breaking flow (crosshair target when omitted)
/efp use <name> [holdTicks] | useon|place <name> <x y z> [face]
/efp attack <name> [entity]          crosshair or named entity (nearest/name/UUID/type)
/efp interact <name> [entity] | interactat <name> [entity] [rx ry rz]
/efp slot <name> <0-8>
/efp drop <name> [mainhand|offhand|slot:<0-40>] [all]
                                     drop main hand / off hand / inventory slot (0-8 hotbar, 9-35 main, 36-39 armor, 40 offhand; legacy `all` = whole main hand)
/efp swap|swapoffhand <name> | swing <name>
/efp chat|say <name> <message...> | cmd|command <name> <command...>

/efp openmenu|openinv <name> <inventory|crafting> | openblock <name> <x> <y> <z>
/efp click <name> <slot|find:item|-999> [left|right|shift|double|drop|dropall|middle]
/efp drag <name> <slots e.g. 1,2,3 or 1-9> [left|right|middle]
/efp find <name> <itemId> | close <name>
/efp recipe <name> <recipeId>        always fails: no CPacketPlaceRecipe in 1.12.2
/efp button <name> <buttonId> | rename <name> <text...>
/efp editbook <name> <hotbarSlot> <page1|page2|...>
/efp sign <name> <x y z> <front|back> <line1> [line2] [line3] [line4]
/efp beacon <name> <effectId|none> [secondary] | trade <name> <index>
/efp pickitem <name> <inventorySlot> not supported in 1.12.2 (fails)

/efp kill <name> | respawn <name>
/efp gamemode <name> <survival|creative|adventure|spectator>
/efp creativegive <name> <itemId> [count] [snbt...]
/efp creativeset <name> <slot 1-45> <itemId> [count] [snbt...]
/efp ride <name> [entity] | dismount <name> | vehiclemove <name> <x y z> | paddle <name> <left> <right>
/efp op <name> <true|false>
/efp dump <name> [full|nbt|mem|state|history|cap]
/efp render <name> [views|obj] [size] [front,left,...]   ask a connected client to render

/efp script run <file> [continue] [--json] | script list | script status | script stop <runId>
```

Notes:

- Creative slots `1-45` follow the 1.12.2 creative inventory layout: 1-4 crafting, 5-8 armor, 9-35 main inventory, 36-44 hotbar, 45 offhand. In `smoke112.exfp`, `creativeset 36 minecraft:diamond 5` corresponds to hotbar slot 0 (`assert slot 0 minecraft:diamond`).
- `assert slot <i>` / `capture ... slot:<item>` use player inventory container indices (hotbar 0-8, main 9-35, armor 36-39, offhand 40).
- SNBT example: `creativegive bot minecraft:diamond_sword 1 {display:{Name:"Test"}}` (`display.Name` is a plain string in 1.12.2).
- `interactat` relative offsets are relative to the target entity; without offsets it hits mid-body (~`eyeHeight * 0.5`).
- `/efp spawn` only accepts `[x y z]`; `facing` / `in <gamemode|dimension>` options exist in the script `spawn` statement.
- `screen` comes from `SPacketOpenWindow`'s `inventoryType` (opening a chest gives `minecraft:chest`; `assert screen chest` matches by substring).
- `/efp tick` is equivalent to script `tick`; `/efp events` with no arguments prints totals, per-type counts and the last 30 entries.

Client-side command (requires a real connected client):

```
/efpclient render views <player> [size] [views]
/efpclient render obj <player>
/efpclient render list
```

---

## Remote render loop (client code compiles, not runtime-verified)

With a real client connected, the server can request renders/comparisons (channel `exfakeplayer`, message ids 0-3, 20 s timeout):

```
/efp render rendertarget            # views 512 by default
/efp render rendertarget obj        # OBJ + MTL + skin
/efp render rendertarget views 384
```

Script actions (async, wait for the client reply):

```text
rendertarget render views 512
rendertarget render obj
```

Automation (the Gradle `runClient` task maps the env vars to system properties; manual launchers need `-Dexfakeplayer.clienttest.*`):

```bash
EFP_CLIENT_AUTOJOIN=1 JAVA_HOME=D:/jdk8 ./gradlew runClient --offline -Dnet.minecraftforge.gradle.test_certs=false
EFP_CLIENT_TEST_PLAYER=rendertarget JAVA_HOME=D:/jdk8 ./gradlew runClient --offline -Dnet.minecraftforge.gradle.test_certs=false
EFP_CLIENT_AUTOJOIN=1 EFP_CLIENT_TARGET="host:port" ...
```

Output: `<client gameDir>/exfakeplayer/renders/<player>_<timestamp>/`; baselines: `<gameDir>/exfakeplayer/baselines/<baseline>/<view>.png` (`actual.png` + `diff.png` go to `<player>_<timestamp>_compare/`).

> Important: the 1.12.2 client side (`client/ClientSetup`, `ViewRenderer` FBO off-screen rendering, `CompareRenderer` pixel comparison, `ObjExporter` model export) has only been **compile-verified**. This environment has no way to run a 1.12.2 dev client end to end, so those features still need a runtime check against a real client. Without a real client the server returns `no connected client available for remote render` immediately.

---

## Java API

```java
import com.lisheng.exfakeplayer.api.*;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

// spawn (1.12.2 uses WorldServer)
ActionResult r = ExFakePlayerApi.spawn(server, "bot1", server.getWorld(0), 0.0D, 65.0D, 0.0D);

// handle
ExFakePlayerApi.get(server, "bot1").ifPresent(bot -> {
    bot.look(0, 0);                              // face +Z
    bot.holdKey(FakeKey.FORWARD, 40);            // hold W for 40 ticks
    bot.execute("mine 10 63 5", result ->        // async mining with completion callback
            LOGGER.info("mine result: {}", result.message()));
    bot.execute("click find:minecraft:stone left");
    bot.dump("cap");
});

// event (Forge main event bus)
MinecraftForge.EVENT_BUS.register(new Object() {
    @SubscribeEvent
    public void onAction(FakePlayerActionEvent e) {
        LOGGER.info("{} -> {} = {}", e.getPlayerName(), e.getAction(), e.getActionResult());
    }
});
```

`execute()` accepts the same action syntax as commands/scripts and returns an `ActionResult` (`SUCCESS` / `STARTED` / `FAILED` / `CANCELLED` + `message()` + `data()`).
Also available: `ExFakePlayerApi.remove(server, name)`, `list(server)`, `runScript(server, scriptName, source, initiator, failFast)`.

---

## Test extension SPI (plugins)

Other mods can extend actions/assertions/capture/fixtures through `com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin` without touching this framework. Loading (both work together, deduplicated by `id()`):

- **Forge event**: listen to `ExFakePlayerTestPluginEvent` on `MinecraftForge.EVENT_BUS` (posted once during `FMLServerStartingEvent`, before any command/script runs):

  ```java
  @Mod.EventBusSubscriber(modid = "mymod")
  public final class MyEvents {
      @SubscribeEvent
      public static void onTestPlugins(ExFakePlayerTestPluginEvent event) {
          event.register(new MyTestPlugin());
      }
  }
  ```

- **ServiceLoader**: ship `META-INF/services/com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin` containing the implementation class name (public no-arg constructor).

Plugins register on `TestExtensions` (Java 8 style):

```java
public final class MyTestPlugin implements ExFakePlayerTestPlugin {
    @Override public String id() { return "mymod-tests"; }

    @Override public void register(TestExtensions x) {
        x.action("mymod:heal", new TestActionHandler() {
            @Override public ActionResult execute(TestContext ctx, List<String> args) {
                ctx.player().setHealth(ctx.player().getMaxHealth());
                return ActionResult.success("healed");
            }
        });
        x.capture("mymod:", new TestCaptureHandler() {                 // capture hp bot mymod:health
            @Override public String capture(TestContext ctx, String field) {
                if ("health".equals(field)) return Float.toString(ctx.player().getHealth());
                throw new IllegalArgumentException("unknown key " + field);
            }
        });
        x.assertion("mymodhp", new TestAssertHandler() {               // assert mymodhp bot > 10
            @Override public ActionResult assertValue(TestContext ctx, List<String> args) {
                return ActionResult.success("ok");
            }
        });
        x.fixture("mymodmark", new TestFixtureHandler() {              // bot fixture mymodmark
            @Override public ActionResult apply(TestContext ctx, List<String> args) {
                return ActionResult.success("fixture done");
            }
        });
    }
}
```

Built-in actions/assertions/fixtures take precedence; use namespaced names (e.g. `mymod:xxx`) to avoid collisions. The 1.12.2 build ships **no** built-in `yvanchuxiuzhen`/artifact integration (`lang112.exfp` only uses `require mod yvanchuxiuzhen` to verify cross-mod presence); implement your own mod's tests via this SPI.

---

## Script DSL

Scripts live in `<serverDir>/exfakeplayer/scripts/` (`.exfp`). Results go to `scripts/results/<runId>.log` (plus `.json`/`.xml`).

```text
# comment
despawn demo_bot
spawn demo_bot at 2 200 2          # spawn at coordinates (also: facing yaw [pitch] / in <gamemode|dimension>)
wait 20                            # wait 20 ticks
server gamemode creative demo_bot  # vanilla command from the server console
server fill 0 199 0 4 199 4 minecraft:stone
demo_bot move 2.5 200 2.5
demo_bot mine 2 200 0              # full breaking flow (waits for completion)
demo_bot assert block 2 200 0 minecraft:air
demo_bot key hold forward 10
demo_bot dump full

set acc 0
loop 3 as i {                      # loop var i = 0,1,2 (runtime loop with break/continue)
    calc acc ${acc} + 2            # + - * / % and parentheses
    demo_bot chat iter ${i}
}
assert var acc 6
capture px demo_bot x
capture pz demo_bot z
demo_bot assert pos ${px} 200 ${pz} 0.5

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
include helper.exfp                # parse-time include of a sibling script
fork worker {                      # concurrent branch: own runner, advances from the next tick
    wait 10
    demo_bot key down forward
}
join worker timeout 100            # wait for the branch; a failed branch fails the main script

# time control
tick freeze                        # pause the world (scripts keep advancing with server ticks)
tick step 5                        # let 5 ticks through one by one
tick unfreeze
wait 100 fast                      # sprint through 100 ticks, then restore the previous sprint state
tick stop                          # reset (20 TPS / cancel freeze and sprint)

# events & packet assertions
clearevents
waituntil event pickup count >= 1 timeout 60
assert event hurt count >= 1 contains demo_bot
demo_bot assert title Victory!
demo_bot assert sound ui.button.click
demo_bot assert packet SPacketChangeGameState count >= 1
capture evn event attack_entity count
capture ttl demo_bot title

# P1: GameTest-style assertions / capture / fixtures / triggers / snapshots / navigation
assert blockstate 4 200 4 facing=east half=bottom
assert redstone 2 200 4 west = 15
assert item minecraft:diamond count = 3 near 4.5 200 4.5 3
assert containerempty 4 200 2
assert containercontains 4 200 2 minecraft:apple count = 5
assert entity @e[tag=boss,limit=1] holding minecraft:iron_sword
assert entity @e[tag=boss,limit=1] nbt Health >= 8
assert entity @e[tag=boss,limit=1] touching 5 200 2
demo_bot assert effect minecraft:speed amp = 1 duration >= 100
demo_bot assert attribute minecraft:generic.movement_speed > 0.05
demo_bot assert score efp_test = 42
demo_bot assert advancement minecraft:story/root
assert mspt < 500
capture inv0 demo_bot inv                  # {"selected":0,"slots":{"0":"minecraft:apple x5"}}
assert var inv0 contains minecraft:apple x5
capture rc raycast 4.5 201.5 2.5 4.5 198.5 2.5
assert var rc minecraft:stone@4,199,2/up
capture ms mspt
capture tp tps
demo_bot fixture save tpl1 4 200 4 5 200 5  # region template (blocks + TileEntity NBT)
demo_bot fixture paste tpl1 at 0 203 0
demo_bot fixture box 3 203 3 5 205 5         # barrier hollow box (optional blockId)
demo_bot fixture clearitems 32
demo_bot fixture playerstate save ps0
demo_bot fixture playerstate restore ps0
snapshot save snap1 0 203 0 1 203 1
demo_bot assert snapshot snap1 diff 1
snapshot clear snap1
demo_bot trigger randomtick 6 201 6 5        # run 5 block random ticks immediately
demo_bot trigger tiletick 5 200 1 auto 0     # schedule a block tick (delay in ticks)
demo_bot trigger blockevent 4 200 2 auto 1 1 # fire a block event (note block etc.)
demo_bot trigger update 4 200 2 light
demo_bot trigger removeentity @e[tag=trash]
demo_bot goto 5.5 200 5.5 tol 0.6 timeout 160
demo_bot follow @e[tag=pet,limit=1] 1.2 timeout 120
demo_bot collect minecraft:diamond 8 timeout 120
demo_bot lookat entity @e[tag=pet,limit=1] eyes
demo_bot raycast 4.5 201.5 2.5 4.5 198.5 2.5

# conditional wait: polled every tick, reuses assertion conditions, 600-tick default timeout
demo_bot waituntil pos 10 64 10 1.0 timeout 200
waituntil block 10 63 5 minecraft:stone timeout 100
waituntil demo_bot alive timeout 100
log tick=${tick} rand=${rand:1:100}
```

Statements:

- Global: `spawn <name> [at x y z] [facing yaw [pitch]] [in <gamemode|dimension>]`, `despawn <name>`, `wait <ticks> [fast]`, `say <text>`, `log <text>`, `stop`, `server <command...>`, `require mod <modId>`, `assert ...`
  - `require mod <modId>`: ends the script as `SKIPPED` when the mod is absent (CI treats it as skipped)
  - `<name> <action ...>`: player-scoped action (same actions as commands/scripts)
  - global time/event/trigger/snapshot statements: `tick <freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status>`, `clearevents` (or `events clear`), `trigger <randomtick|tiletick|blockevent|update|removeentity> ...`, `snapshot save <name> <x1 y1 z1> <x2 y2 z2> | snapshot clear <name> | snapshot list`
  - `wait <ticks> fast`: enables sprint until N ticks elapse, then restores the previous sprint state (also restored when the script ends/stops)
  - `trigger` and `snapshot` may also be used as player actions (`bot trigger ...`, acting in the bot's world)
- Control flow & concurrency (compiled into jumps at parse time; `}` may share a line with `elif`/`else`)
  - `if <cond> { ... } elif <cond> { ... } else { ... }`, `while <cond> { ... }`, `loop <count> [as <var>] { ... }` (runtime counted loop)
  - `break` / `continue` (inside loops only); more than 200000 backward jumps fails as an infinite loop
  - `include <file>`: expands a sibling script at parse time (max depth 8, cyclic includes rejected)
  - `fork <label> { ... }` starts a concurrent branch (own runId/result file/pc, a copy of parent variables — **variable changes in a branch are not propagated back**; world and fake players are shared); `join <label> [timeout <ticks>]` waits for it (default 600 ticks): the join passes only if the branch is `COMPLETED` without failures; branches not joined when the main script ends are stopped
  - conditions use the same syntax as `waituntil` (`var`/`block`/`blockstate`/`blocknbt`/`redstone`/`item`/`entity`/`container`/`containerempty`/`containercontains`/`event`/`snapshot`/`mspt` or `<player> <assert condition>`), with an optional `not` prefix
- Variables: `set <name> <value...>`, `calc <name> <expr...>` (`+ - * / %`, parentheses, unary signs), `capture <var> ...`
  - Player capture fields: `x/y/z/yaw/pitch/health/food/xp/selectedslot/vehicle/dimension/gamemode/alive`, `slot:<itemId>`, `count:<itemId>`, `pd:<persistentKey>`, `cap:<name>` (plugin capture prefix first, otherwise entity persistent data key), `state:<snapshotKey>`
    - P1 additions: `inv` (deterministic compact JSON, e.g. `{"selected":0,"slots":{"0":"minecraft:apple x5"}}`), `effect:<effectId>` (remaining ticks), `effectamp:<effectId>` (amplifier, -1 if absent), `attr:<attributeId>` (current attribute value, e.g. `minecraft:generic.movement_speed`), `score:<objective>`, `adv:<advancementId>` (`1`/`0`)
    - Client packet semantics: `title`, `subtitle`, `actionbar`, `screen` (`SPacketOpenWindow` `inventoryType`, e.g. `minecraft:chest`), `lastsound`, `lastparticle`, `lastbossbar` (always empty in 1.12.2), `pkt:<PacketSimpleName>` (packet count since spawn or `packets clear`)
  - Server-level capture: `capture <var> mspt` (average MSPT over the last 100 ticks), `capture <var> tps` (estimated from MSPT), `capture <var> raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]` (`blockId@x,y,z/face` or `miss`)
  - Event capture: `capture <var> event <type> count` (entries since the last `clearevents`), `capture <var> event <type> last [summary|tick|<data field>]`
  - World observation:
    - `capture <var> e:<selector> health|alive|name|x|y|z|effect:<effectId>|effectamp:<effectId>|nbt <nbtPath>` — `effect:` returns remaining ticks (0 if absent), `effectamp:` returns amplifier (-1 if absent); `nbt` reads entity NBT via `writeToNBTOptional`
    - `capture <var> block <x> <y> <z> <nbtPath>` — block entity NBT (incl. `ForgeData`), dotted path with `[n]` list indices, e.g. `ForgeData.foo`, `Items[0].id`
    - `capture <var> container <x> <y> <z> <slot>` — container slot item id (`minecraft:air` for empty)
  - Substitution: `${name}` (unknown names are left as `${name}`), `${tick}`, `${rand:min:max}`
- Selectors: `@e/@p/@a` plus `[tag=,type=,name=,limit=,r=/distance=,sort=]` (`type` supports `!` negation; other arguments ignored). 1.12.2 has no `/tag` command (use `/scoreboard players tag` or summon NBT `Tags`); select fake players with `name=bot`. Without a radius the selector scans all loaded entities and fake players in the world, sorted by distance to the observation origin (initiator or first fake player).
- Assertions:
  - `assert var <name> [op] <value>` — ops `= == != > >= < <=`; numeric when both sides parse as numbers, otherwise case-insensitive string; `assert var <name> contains <text...>` does a substring match (words joined by spaces)
  - `assert block <x> <y> <z> <blockId>`; `assert blockstate <x> <y> <z> <prop=value> [prop=value ...]` — validates 1.12.2 block state properties one by one (lists available properties/values on failure)
  - `assert redstone <x> <y> <z> [<direction>] <op> <power>` — without a direction, the best of the six neighbour signals; with a direction, the signal that neighbour emits into the current cell
  - `assert blocknbt <x> <y> <z> <nbtPath> [op] <value>`
  - `assert item <itemId|*> count <op> <n> [near <x> <y> <z> [radius]]` / `assert item <itemId|*> exists|notexists [near ...]` — total item count across item entities (whole world by default, `near` radius defaults to 8)
  - `assert container <x> <y> <z> <slot> <itemId|empty>`; `assert containerempty <x> <y> <z>`; `assert containercontains <x> <y> <z> <itemId> [count <op> <n>]` (default `count >= 1`, summed across slots)
  - `assert entity <selector> exists|notexists|count <op> <n>|health <op> <value>|effect <effectId> <op> <ticks>|holding <itemId|offhand:<itemId>>|inventory <itemId> [minCount]|nbt <nbtPath> [<op>] <value>|touching <x> <y> <z>` — `inventory` supports players and `EntityVillager`; `touching` checks whether the entity AABB intersects the block collision box
  - `assert snapshot <name> [same|diff <n>]` — compare against `snapshot save` (block states + TileEntity NBT per position, ≤8 sample diffs listed)
  - `assert mspt <op> <value>` — assert the average MSPT of the last 100 ticks
  - `assert event <type> [count <op> <n>] [contains <text...>]` — event assertion (default count >= 1; `contains` must come last, substring match on the event summary)
  - `assert chat <text>` / `assert chatnot <text>` (scans chat received by all simulated clients, including actionbar)
  - `assert blocktag ...` / `assert bossbar ...` — unsupported in 1.12.2 and return explicit failures ("block tags are not available in Minecraft 1.12.2" / "bossbar packets are not available in Minecraft 1.12.2")
  - `assert render [player] <view> <baseline> <threshold>` — ask a connected client to off-screen render a view and compare with the baseline PNG (not runtime-verified)
  - Plugin assertions: `assert <pluginAssertName> ...`
  - Note: world/server-only assertions (`item`/`container`/`containerempty`/`containercontains`/`blockstate`/`blocktag`/`redstone`/`snapshot`/`mspt`/`entity`/`event`/`blocknbt`/`var`/`chat`/`chatnot`) may be written top-level or with a `<bot> assert ...` prefix (equivalent)
  - Event types (`EventLog`, counted since the last `clearevents`, last 1024 kept in a ring buffer): `join`, `leave`, `respawn`, `dimension`, `hurt`, `death`, `block_break`, `block_place`, `use_block`, `use_item`, `interact_entity`, `interact_entity_at`, `attack_entity`, `pickup`, `container_open`, `container_close`, `chat`, `advancement`, `sleep`
- Player assertions (`<name> assert ...`):
  `alive|dead|held <item>|inv <item> [count]|slot <i> <item>|menuslot <i> <item>|cursor <empty|itemId>|menu <name>|health <op> <value>|pos <x> <y> <z> [tol]|block <x y z> <id>|chat <text...>|chatnot <text...>|title|subtitle|actionbar <text...>|screen <idContains>|sound <idContains> [count <op> <n>]|particle <idContains> [count <op> <n>]|packet <PacketSimpleName> [count <op> <n>]|effect <effectId> [amp <op> <n>] [duration <op> <n>]|attribute <attributeId> <op> <value>|score <objective> <op> <value>|advancement <advancementId>`
  - `dead` is `player.isDead || getHealth() <= 0` (1.12.2 does not set `isDead` on player death)
  - `menu <name>` matches the `openContainer` simple class name by substring (`ContainerPlayer`, `ContainerChest`, `ContainerWorkbench`, …)
  - `inv <item> [count]`: without count requires > 0; with count requires ≥ count
- Test state control (player actions):
  - ActionPack: `key <key> once|continuous|interval <ticks>`, `stop` (halts all continuous actions/keys/interval tasks/mining/use; also cancels navigation), `drop [mainhand|offhand|slot:<0-40>] [all]`, `jump`, `wakeup`, `packets clear|status`
  - Navigation & raycast: `goto <x y z> [tol <d>] [timeout <ticks>]`, `follow <selector> [distance] [timeout <ticks>]`, `collect <itemId|nearest|any|*> [radius] [timeout <ticks>]`, `lookat entity <selector> [eyes|feet|closest]`, `trigger <...>`, `raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]`
  - `useair [times]` — sends `CPacketPlayerTryUseItem` without raycast
  - `sneak <on|off|toggle>` — via real `CPacketEntityAction`
  - `pdset <key> <value>` / `pdget <key>` — entity persistent NBT (`Entity#getEntityData()`, i.e. ForgeData); value types auto-detected (bool/int/long/double/string)
  - `blockdata merge <x> <y> <z> <snbt>` — like `/data merge block`
  - `containerset <x> <y> <z> <slot> <item> [count] [snbt]` (`empty`/`air` clears)
  - `cooldown clear [itemId|all]` — clears the reflected `CooldownTracker`
  - `fixture platform <radius>` — stone platform under the bot at `floor(y)-1` (radius 0-16)
  - `fixture arena [radius]` — clears weather/time, difficulty NORMAL, disables `doMobSpawning/doDaylightCycle/doWeatherCycle/mobGriefing`, builds an isolated platform (default radius 8)
  - `fixture player` — clears inventory/armor/offhand/cursor, potions, fire; heals; resets food/xp/sneak/sprint/movement input; clears persistent data; teleports to world spawn
  - `fixture playerdata` — removes the bot (saving data), deletes `<worldDir>/playerdata/<uuid>.dat(.dat_old)`, respawns with the same UUID, position, dimension and game mode
  - `fixture save <name> <x1 y1 z1> <x2 y2 z2>` / `fixture paste <name> [at <x y z>]` — save/paste region templates (block states + TileEntity NBT; aligned by min corner; original position by default; max 262144 blocks; in memory only, cleared on restart)
  - `fixture box <x1 y1 z1> <x2 y2 z2> [blockId]` — hollow cuboid shell (default `minecraft:barrier`)
  - `fixture clearitems [radius]` — removes item entities around the bot (default 16, range 1-128)
  - `fixture playerstate save|restore <name>` — save/restore the full player NBT (position/rotation/inventory/effects/health/xp/game mode…; restore explicitly applies `playerGameType`, re-sends held item/position sync and syncs inventories)
  - `cleanup entities tag:<tag>|type:<entityId>|@e[...]` — removes matching entities (skips all players, loaded entities only)
  - `cleanup blocks <x1> <y1> <z1> <x2> <y2> <z2>` — fill air (max 32768 blocks)
  - `random seed <long>` / `random next <double>` — deterministic random control (see below)
  - `net delay <ticks> [jitter]` / `net reorder <on|off>` / `net clear` / `net status` — clientbound delay/jitter/reorder; `net clear` delivers queued packets immediately
  - `disconnect` / `reconnect` — drop the simulated connection; or log back in with the same UUID/position/game mode to verify playerdata/inventory sync
  - `render [target] [views|obj] [size] [views]` — async client render request
- Conditional wait: `waituntil <condition...> [timeout <ticks>]` (default 600 ticks), reuses `block/blockstate/blocknbt/redstone/item/container/containerempty/containercontains/entity/var/event/chat/chatnot/snapshot/mspt` and player assertions (`waituntil bot alive`, `bot waituntil pos ...`)
- Failure policy: stop on first failure by default (`/efp script run <file>`); `continue` keeps going.

Examples: `examples/features/` (P0: `tick_control.exfp`, `action_pack.exfp`, `control_flow.exfp` + `flow_helper.exfp`, `events_packets.exfp`; P1: `p1_asserts.exfp`, `p1_fixtures.exfp`, `p1_navigation.exfp`, driven by `_test/run_feature_pack.sh`); baseline regression: `examples/smoke112.exfp`, `examples/full112.exfp`, `examples/lang112.exfp`, `examples/skip112.exfp`.

---

## Structured results & CI

- `results/<runId>.json` — state (`COMPLETED`/`FAILED`/`STOPPED`/`SKIPPED`), successes/failures, durations (ticks + ms), file paths and `cases[]`: `line`, `type`, `name`, `status` (`OK`/`FAILED`/`CANCELLED`/`SKIPPED`), `message`, `startTick`/`endTick`/`durationTicks`; assertions also carry `actual`/`expected`/`op`.
- `results/<runId>.xml` — JUnit XML (`<testsuite>`, one `<testcase>` per case; `<failure>` / `<skipped>`).
- Machine-readable launch ack: `efp script run <file> --json [continue]` → single-line JSON with `runId` and `json` path.

Sequential CI runner:

```bash
node _test/run_suite.cjs smoke112.exfp full112.exfp
# env: RCON_HOST / RCON_PORT (default 25575 — use 25579 for the 1.12.2 test server) / RCON_PASS / EFP_SUITE_TIMEOUT
```

Prints `PASS/FAIL/SKIP` per script (with failing line numbers and actual/expected), writes `results/suite_<ts>.json`, exits non-zero on any failure/timeout. Suites are intentionally sequential (scripts spawn/despawn fixed bot names). `_test/run_regression.sh` wraps copying + running the 4 bundled scripts against `server/`; `_test/run_feature_pack.sh` copies and runs the 7 P0+P1 feature scripts.

### Fault injection & deterministic random

- `random seed <long>` rewrites the `AtomicLong` seed of `world.rand`: `(seed ^ 0x5DEECE66DL) & (2^48-1)`.
- `random next <double>` fixes the low 27 bits of the target 53-bit `nextDouble` mantissa, enumerates 2^21 low-bit candidates, inverts two LCG steps and sets the state whose next `nextDouble()` is closest to the target (error ≤ 2^-26, usually exact; not every 53-bit output is reachable).
- `net delay/reorder` queues clientbound packets in the simulated client (same-tick delivery can be reversed); teleport acks are delayed too.
- `reconnect` removes and re-adds the player with the same offline UUID/position/game mode; playerdata (inventory) and world containers persist.

---

## dump output

`/efp dump <name> full` writes JSON `{dumpedAt, serverTick, kind, identity, data}` into `<serverDir>/exfakeplayer/dumps/`:

- `identity` (always present): `name`/`uuid`/`entityId`/`dimension`/`x`/`y`/`z`/`yaw`/`pitch`/`alive`/`health`/`maxHealth`/`absorption`/`food`/`saturation`/`xpLevel`/`gameMode`/`selectedSlot`/`onGround`/`sneaking`/`sprinting`/`ticksExisted`, `effects[]`, `tags[]`, `inventory` (non-empty slots with item/count/meta/nbt), `persistentData` (`getEntityData()`, i.e. ForgeData)
- `dump full`: `data` = `nbt` (`writeToNBT`), `state` (controller snapshot), `menu` (container slots), `memory` (JVM used/total/max, pools, uptime, threads), `history` (recent actions), `client` (`receivedPackets`/`ackedTeleports`/`selectedSlot`/`disconnected`/`currentScreen`/`recentScreens`/`chatTail`); also writes `*_full.snbt`
- `dump nbt` (`data.nbt` + `*_nbt.snbt`), `dump mem` (`data.memory`), `dump state` (`data.state` + `data.menu`), `dump history` (`data.history`), `dump cap` (`data.note` + `data.persistentData`; there is no attachment system in 1.12.2)

---

## How it works

1. **Real join**: `new EntityPlayerMP(server, world, new GameProfile(uuid, name), new PlayerInteractionManager(world))` → `new NetHandlerPlayServer(server, simNet, player)` → `PlayerList#initializeConnectionToPlayer(simNet, player, handler)`, then teleported to the target position. The offline UUID is derived from `OfflinePlayer:<name>` and stays stable across spawn/despawn.
2. **Simulated client**: `SimulatedNetworkManager extends NetworkManager`, injects an `EmbeddedChannel` into the `channel` field, calls `NetworkDispatcher.allocAndSet(this)` and sets its `connectionType` enum to `MODDED` (otherwise Forge NPEs when sending the recipe book during login). It overrides `sendPacket` (both overloads), `isChannelOpen`, `closeChannel`, `getRemoteAddress`, `isEncrypted`, auto-acks `SPacketPlayerPosLook` via `CPacketConfirmTeleport` → `processConfirmTeleport`, and records `SPacketChat` (with `ChatType.GAME_INFO` flagged), `SPacketOpenWindow`, `SPacketHeldItemChange`, `SPacketDisconnect`. Fault mode queues outbound packets until `tick(serverTick)` or `clearNetworkFault()` delivers them.
3. **Tick driving**: `ServerTickEvent.START` → `TickControl.beginTick()` decides whether this tick is active → `FakePlayerManager.tickPre()`: `keys.preTick()` writes movement input and `setAIMoveSpeed` (from `MOVEMENT_SPEED`, ×1.3 when sprinting), triggers `player.jump()` when grounded, `tickNavigation()` drives pathfinding, then calls `player.onUpdateEntity()` to run player physics/collision/falling (1.12.2 world tick does not run player physics). `END` → only when the tick is active, `tickPost()`: scheduler, key timers, simulated client queue, `player.connection.processPlayer(CPacketPlayer.PositionRotation)` (real movement validation/landing/fall damage path); `ScriptManager.tick()` and `RenderRequests.tick()` always advance, frozen or not.
4. **Keys**: movement keys write input fields; action keys call the matching `PlayerActions`. ActionPack `once`/`continuous`/`interval` run through `ActionScheduler` periodic tasks or repeated `CPacketEntityAction`.
5. **Mining**: `CPacketPlayerDigging` START, progress accumulated by `getPlayerRelativeBlockHardness`, polled until the block turns to air (or timeout), completing via the server's `processPlayerDigging` (drops included), then STOP/ABORT. `stop` aborts in-flight mining/hold-use.
6. **GUI**: `CPacketClickWindow` (real `windowId`/`actionNumber`/`ClickType`/clicked stack) → `NetHandlerPlayServer#processClickWindow` → `Container#slotClick`; `close` uses `CPacketCloseWindow`; `openmenu crafting` places a temporary crafting table in front of the bot and right-clicks it, restoring the original block when the container closes.
7. **Packet factories**: ForgeGradle's userdev (MCP) classes expose convenience constructors/getters that the production server jar does not. All packets are built through `Packets` (no-arg constructor + reflected field writes) and read via `Packets.read(packet, "mcpName", "field_srg")` (searches the hierarchy, MCP name first, then SRG), so behaviour is identical on `runServer` and the production jar.
8. **Other production adaptations**: `GameType` resolved by scanning `values()` (no `getByName`); item cooldowns cleared by reflecting the `CooldownTracker` field on `EntityPlayer` and its map; player death = `isDead || getHealth() <= 0`.
9. **Remote render**: `SimpleNetworkWrapper` channel `exfakeplayer` with message ids 0-3 (render request / compare request / render result / compare result, UTF-8 string payloads). Server `RenderRequests` keeps a pending table (400-tick = 20 s timeout) and picks the first non-fake online client; client `ClientSetup` drains jobs in client ticks, `ViewRenderer` renders views via FBO, `CompareRenderer` records/compares baselines, `ObjExporter` exports OBJ+MTL+skin from `ModelPlayer`, and results go back through the channel to the command sender or script callback.
10. **Tick time control (ASM coremod instead of Mixin)**: `ExFakePlayerCorePlugin` (`@IFMLLoadingPlugin`, `@TransformerExclusions("com.lisheng.exfakeplayer.asm.")`) is registered via the jar MANIFEST (`FMLCorePlugin` + `FMLCorePluginContainsFMLMod: true`; dev runs load it via `fml.coreMods.load` in `build.gradle`) and returns `MinecraftServerTransformer` (ASM5, `ClassWriter(COMPUTE_MAXS)`), which rewrites exactly two places in `net.minecraft.server.MinecraftServer`: (1) injects `if (!TickControl.allowTickChildren()) return;` at the head of `updateTimeLightAndEntities`/`func_71190_q` — while frozen with no step budget the world/entities/block entities stop ticking, but `ServerTickEvent`, scripts and commands keep running; (2) in `run()` replaces the `Thread.sleep(J)V` call with `TickControl.sleep(J)V` (returns immediately while sprinting) and the `ldc2_w 50L` constant with `TickControl.tickPeriodMs()J` (sprint = 1 ms; custom rate = `max(1, round(1000/rate))` ms; default 50 ms). `TickControl` also computes the average MSPT of the last 100 ticks (reflecting `tickTimeArray`/`field_71311_j`); `ServerTickEvent.START` calls `beginTick()` to decide whether this tick drives fake players, and `END` calls `tickPost()` only on active ticks. `stop`/server stop reset to the default 20 TPS (50 ms).
11. **Server event log**: `ServerEventLogger` (`@Mod.EventBusSubscriber` static `@SubscribeEvent` methods) listens to 1.12.2 Forge events: `PlayerLoggedInEvent/PlayerLoggedOutEvent/PlayerRespawnEvent/PlayerChangedDimensionEvent/LivingHurtEvent/LivingDeathEvent/BlockEvent.BreakEvent/BlockEvent.EntityPlaceEvent/PlayerInteractEvent.RightClickBlock/RightClickItem/EntityInteract/EntityInteractSpecific/AttackEntityEvent/EntityItemPickupEvent/PlayerContainerEvent.Open/Close/ServerChatEvent/AdvancementEvent/PlayerSleepInBedEvent`; block/item/entity ids come from `Block.REGISTRY.getNameForObject` / `Item.REGISTRY.getNameForObject` / `EntityList.getKey` (dimension names map 0/-1/1). `PlayerActions.chat` posts Forge `ServerChatEvent` before broadcasting (listeners can cancel/rewrite), and the simulated client records `SPacketChat` (actionbar included). Entries go into `EventLog` (one per server, 1024-entry ring + per-type counters, stamped with `server.getTickCounter()`, cleared by `clearevents`).
12. **Simulated client packet semantics**: `SimulatedNetworkManager` counts each delivered packet by simple class name and parses semantics: `SPacketTitle` (`type`/`field_179812_a` → TITLE/SUBTITLE/ACTIONBAR/CLEAR/RESET, `message`/`field_179810_b`), `SPacketSoundEffect` (`sound`/`field_186979_a`), `SPacketCustomSound` (`soundName`/`field_149219_a` — this is what 1.12.2 `/playsound` actually sends), `SPacketParticles` (`particleType`), `SPacketOpenWindow` (`inventoryType`/`field_148907_b` → `currentScreen`), `SPacketChangeGameState` (`state`/`field_149140_b`, `value`/`field_149141_c` mapped to change_game_mode/win_game/start_raining/…); these go into `packetNotes` (last 256) and `latestTitle/Subtitle/Actionbar` caches; `packets clear` resets counts and caches.
13. **Script control flow**: `ScriptParser` now does "lines → AST → flat ops with jump targets": `if/elif/else`, `while`, runtime `loop`, `break/continue` compile to `JUMP`/`JUMP_IF_FALSE` (condition tokens stored in `ScriptOp.cond`, evaluated at runtime by reusing `waituntil` evaluation with `not` support; >200000 backward jumps fails as an infinite loop); `include` expands at parse time (max depth 8, cyclic include errors); `fork <label>` creates an independent `ScriptRunner` in `ScriptManager.startFork` (own runId/result file/variable copy, shared `branches` map for nested forks), `join` polls the branch state and propagates failure, and the main script's `finish` stops branches that were never joined. `}` sharing a line with `elif`/`else` is split during lexing. (All Java 8 compatible: anonymous classes, no lambdas/streams in the DSL layer.)
14. **ActionPack & selectors**: `KeySimulator` adds `once` (use = crosshair right-click, attack = crosshair attack), `continuous` (attack every 5 ticks, use stays held) and `interval <ticks>` (first run immediately, then periodic), plus `stopAll` (releases keys, cancels hold/press/interval/combo tasks, `abortActiveMine`, `endUse`, and cancels navigation); `PlayerActions.drop(target, all)` sends real `CPacketPlayerDigging` (DROP_ITEM/DROP_ALL_ITEMS) for the main hand and splits the inventory stack for offhand (container slot 40)/`slot:N`, dropping via `player.dropItem(dropped, false, true)` (40-tick pickupDelay, thrower, toss motion — so the bot does not instantly re-pick it up); `jump` calls `player.jump()` when grounded with `motionY <= 0`; `wakeup` uses `wakeUpPlayer`; `SelectorUtil` parses `@e/@p/@a[...]` (`tag/type/name/limit/r|distance/sort`, `!` negation on type) and scans `world.loadedEntityList` plus fake players; `PlayerActions.teleport`, `FakePlayerManager.spawn` and `FixtureActions.restorePlayerState` call `player.setPosition(posX, posY, posZ)` after `setPositionAndRotation`/`setPositionAndUpdate` to resync `boundingBox` (those 1.12.2 methods do not update the AABB). `/efp run`/direct action commands invoked from off-thread callers such as RCON hop to the server thread via `server.addScheduledTask`, avoiding `PacketThreadUtil.checkThreadAndEnqueue` throwing `ThreadQuickExitException`.
15. **P1 assertion/observation library**: `ScriptRunner` adds `TRIGGER`/`SNAPSHOT` ops and server/player assertions: `blockstate` via `IBlockState.getPropertyKeys`/`IProperty.parseValue` with available values on failure; `blocktag` fails explicitly (no block tags in 1.12.2); `redstone` takes the max of `world.getRedstonePower(pos.offset(f), f)` over the six `EnumFacing`s, or the given direction only; `item` counts total items on `EntityItem`s (`ItemSpec.matches`, `*` wildcard); `container*` via `IInventory`; `entity` assertions use `SelectorUtil` with fields `count/health/holding/inventory/nbt/touching`: `holding` matches main/offhand via `ItemSpec`, `inventory` supports player inventory and `EntityVillager` inventory, `nbt` reads `writeToNBTOptional(new NBTTagCompound())` and compares through a generic NBT path, `touching` intersects `IBlockState.getBoundingBox(world, pos).offset(pos)` with `getEntityBoundingBox()`; player `effect` (`PotionEffect` + `Potion` registry), `attribute` (`SharedMonsterAttributes` static field mapping + `getEntityAttribute`), `score` (`Scoreboard.getOrCreateScore`), `advancement` (`AdvancementManager.getAdvancement` + `PlayerAdvancements.getProgress`); `capture` adds `inv` (deterministic compact JSON), `effect:`/`effectamp:`/`attr:`/`score:`/`adv:`, `raycast` (`world.rayTraceBlocks(from, to, fluid, false, false)`, `blockId@x,y,z/face` or `miss`), `mspt`/`tps` (`TickControl.averageMspt` over the last 100 ticks), client semantics fields `title/subtitle/actionbar/screen/lastsound/lastparticle/pkt:<name>` and `event <type> count|last [field]`. World/server-only assertions under `<bot> assert ...` are delegated to the server implementation by `isServerOnlyAssert` (including `chat`/`chatnot`).
16. **Fixtures, deterministic triggers & snapshots**: `RegionTemplates` stores `IBlockState[]` + `TileEntity.writeToNBT(new NBTTagCompound())`; paste calls `world.setBlockState(cursor, state, 2)` then `readFromNBT` on a copy with rewritten x/y/z and `markDirty()`; `SnapshotStore` compares states (`==`) and TileEntity NBT via a custom recursive `nbtEquals` (1.12.2 `NBTTagCompound` has no `equals`: compares key sets and recursively compares `NBTTagList`/primitive tags), reporting diff counts and ≤8 samples; `FixtureActions` adds `box` (default `minecraft:barrier` shell, `setBlockState(..., 3)`), `clearitems` (`getEntityBoundingBox().grow(r, r, r)` + `getEntitiesWithinAABB(EntityItem.class, box)`, then `setDead` + `removeEntity` — 1.12.2 `AxisAlignedBB.expand` only grows the positive side, so radius searches must use `grow`), `playerstate` (`player.writeToNBT(tag)` / `readFromNBT(saved.copy())`, explicit `GameType.getByID(playerGameType)` + `setGameType`, re-sends `SPacketHeldItemChange`, `setPlayerLocation` followed by `setPosition` to resync the AABB, `inventoryContainer.detectAndSendChanges()` and open-container sync); `WorldTriggers` calls `state.getBlock().randomTick(world, pos, state, world.rand)` (re-reading the state every iteration), `world.scheduleUpdate`, `world.addBlockEvent`, `notifyNeighborsOfStateChange`/`updateComparatorOutputLevel`/`checkLight`, and `removeentity` uses `SelectorUtil` (skipping players) then `setDead` + `removeEntity`; templates/snapshots/player states live in per-server `IdentityHashMap`s cleared on `ServerStoppedEvent`.
17. **Server-side pathfinding**: `Navigation` runs 4-direction A* on foot-level block cells (standable = no full collision box in feet+head cells and not liquid/fire/lava/cactus + full collision block below with `maxY ≥ 1` and height `≥ 1`; flat cost 1, 1-block step-up cost 2, 1-3 block drop cost 1+0.5×drop; capped at 8000 expansions and a ±6 height window). Every tick after `keys.preTick()` and before `onUpdateEntity()`, `tickNavigation` overwrites `rotationYaw/rotationYawHead/renderYawOffset = yaw` and sets `moveForward = 1`, calling `player.jump()` directly when stepping up or stuck (10-tick cooldown). A waypoint is reached within 0.35 horizontal radius and |dy| ≤ 0.85; stuck for 80 ticks / timeout / no path fails. `follow` replans every 10 ticks (`nearest` normalizes to `@e[type=!minecraft:player,limit=1]`), `collect` waits in place within 1.15 blocks to pick items up (40-tick timeout) and searches item entities with `getEntityBoundingBox().grow(radius, radius, radius)`; `stop` cancels navigation with CANCELLED, player removal/server stop cancels silently (`cancelSilently`).

---

## Differences vs the 1.21.1 version / 1.12.2 specifics

- **Tick time control uses a Forge coremod (ASM bytecode transformer) instead of Mixin**: no Mixin dependency; it rewrites the `MinecraftServer.run()` sleep duration and the head of `updateTimeLightAndEntities`; changing `rate`/`sprint` affects the whole server tick cadence (scripts and commands still advance).
- **`assert blocktag` is unavailable**: 1.12.2 has no block tags; it fails with `block tags are not available in Minecraft 1.12.2`. Use `assert blockstate` / `assert block` instead.
- **No bossbar packets**: `assert bossbar` fails with `bossbar packets are not available in Minecraft 1.12.2`; `lastbossbar`/`bossbar` capture carry no data.
- **Client packet semantics differ**: 1.12.2 `/playsound` sends `SPacketCustomSound` (logged as `sound <soundName>`); `screen` comes from `SPacketOpenWindow`'s `inventoryType` (e.g. `minecraft:chest`, whereas 1.21.1 reports `minecraft:generic_9x3`); `/title` text is a JSON component (`/title <player> title {"text":"..."}`).
- **`assert blockstate` is supported**: validated through 1.12.2 `IProperty` values (e.g. `assert blockstate 12 100 12 facing=east half=bottom`, `age=1`); `/setblock` also accepts `facing=east,half=bottom` property syntax.
- **Item/block id differences**: item NBT uses the 1.12.2 format `{Item:{id:"minecraft:diamond",Count:3b},PickupDelay:32767s}`; sugar cane is `minecraft:reeds` and its `randomTick` requires adjacent water to survive, so place water before testing `trigger randomtick`.
- **No `/data` or `/execute` commands**: use the `blockdata merge` action for block NBT, `containerset` for container slots, and `capture block/container` plus framework assertions for checks.
- **Radius search & AABB sync**: 1.12.2 `AxisAlignedBB.expand` only grows the positive side, so the framework uses `grow` everywhere; `setPositionAndRotation`/`setPositionAndUpdate` do not update `boundingBox`, so the framework calls `setPosition` after spawn/teleport/playerstate restore.
- **Event log types**: 1.12.2 supports `join/leave/respawn/dimension/hurt/death/block_break/block_place/use_block/use_item/interact_entity/interact_entity_at/attack_entity/pickup/container_open/container_close/chat/advancement/sleep` (no `trade` like 1.21.1).
- **`/efp spawn` command has no `facing/in`**: those options exist only in the script `spawn` statement.
- **RCON/off-thread callers**: `/efp run` / `/efp <action>` triggered off the main thread (e.g. RCON) are queued onto the server thread via `addScheduledTask` (immediate ack `queued action on server thread`, actual result follows as chat feedback); `/efp script run` always ticks on the main thread.
- **Client rendering/compare/OBJ**: implemented and compiled, but not runtime-verified in this environment.
- **Unsupported actions**: `recipe` (no `CPacketPlaceRecipe` in 1.12.2) and `pickitem` return explicit failures.
- **`openmenu crafting`** places a temporary crafting table and restores it on close; **`openblock <pos>`** is a real right-click on an existing block.
- **`cap:`**: no capability/attachment enumeration in 1.12.2; it tries plugin capture prefixes first and then reads an entity persistent data key (ForgeData).
- **No `/tag` command**: selectors support `tag=` (reading `getTags()`), but tagging entities requires `/scoreboard players tag <entity> add <tag>` or summon NBT `Tags:["tag"]`; select fake players by `name=<name>`.
- **No 1.20+ packets/entities** (`marker`, `display`, `damage` command, etc.); tests use `attack`/`kill`/`effect`.
- **Dev vs production**: packet construction/reading goes through `Packets` reflection (MCP first, SRG fallback); `GameType`/`CooldownTracker` are adapted as well.
- **No built-in `yvanchuxiuzhen` integration plugin**; implement it with the test extension SPI.
- **`spawn` syntax**: scripts use `spawn <name> [at x y z] [facing yaw [pitch]] [in <gamemode|dimension>]`; commands use `/efp spawn <name> [x y z]` (no `at`).
- **Capture selectors** support `tag/type/name/limit/r|distance/sort` only (`type` supports `!` negation).

---

## Known limitations

- Client-side render export/compare and the auto-join client flow require a real 1.12.2 client; only compilation is verified here. Headless servers can still use dump and script assertions.
- Offline servers show the default skin for fake players (offline profiles carry no texture property).
- `chat` goes through the server `PlayerList#sendMessage` broadcast path (after posting `ServerChatEvent`).
- `/efp cmd` executes with the fake player's own permission level; use `/efp op <name> true` first (writes `ops.json`).
- Vehicles: `ride` uses the real entity interact packet; `vehiclemove` is a packet-driven teleport-style sync, `paddle` only sends the paddle animation packet — no full client boat physics (buoyancy/steering/collision drag).
- `assert render` needs a connected client and an existing (or first-time recorded) baseline; no visual example scripts are bundled for 1.12.2 because the client path is unverified.
- `cleanup blocks` is capped at 32768 blocks; `fixture platform/arena` only touch chunks loaded around the bot.
- Navigation assumes full-block collision terrain: water/lava/fire/cactus are impassable; slabs/stairs/doors/fence gates/ladders/boats are not recognized (fails after being stuck for 80 ticks); a bot can run only one navigation task at a time (call `stop` or wait before another `goto/follow/collect`); navigation overwrites `moveForward/yaw` every tick and conflicts with `key` movement from the same script or a fork branch; `collect` waits 40 ticks for items still on pickup delay and then fails.
- `fixture save/paste` templates, `snapshot` snapshots and `fixture playerstate` data live in memory only (per server instance, cleared on restart) with a 262144-block (64³) volume cap; snapshot comparison uses full TileEntity NBT, so still-changing containers/hoppers show up as diffs.
- `fixture playerstate restore` restores player NBT via `readFromNBT` and explicitly re-applies the game mode (vanilla only reads `playerGameType` during login); it does not restore a menu opened on the client side and does not reset capability/cooldown caches.
- `trigger randomtick` calls `Block.randomTick` once directly (ignores `randomTickSpeed`); `trigger blockevent` relies on the world processing the block event next tick while the block is still there; `trigger tiletick` only schedules a block tick; `trigger removeentity` calls `setDead/removeEntity` directly without death/drop processing.
- Tick time control depends on the coremod matching `MinecraftServer` internals (method names `updateTimeLightAndEntities`/`func_71190_q` and the `run()` `Thread.sleep(50L)` shape); if a different Forge/decompile mapping changes the bytecode structure, `MinecraftServerTransformer` needs updating (verified on both the production reobf jar and dev environment).
- 1.12.2 script item NBT uses the legacy format: `{Item:{id:"minecraft:diamond",Count:3b},PickupDelay:32767s}` (`Count` is a byte, `tag` holds item NBT); there is no `/item replace` command — use the framework action `containerset <x y z> <slot> <item> [count]`.
- `blocktag` and `bossbar` assertions are explicitly unsupported in 1.12.2; `assert blockstate` only covers 1.12.2 block properties.

---

## Layout

```
1.12.2exfakeplayer/
├─ build.gradle / gradle.properties / settings.gradle   ForgeGradle 3.0.197 + Gradle 4.9 wrapper
├─ local-repo/                        offline Maven repo (delisted 1.12.2 libs + client pom)
├─ src/main/java/com/lisheng/exfakeplayer/
│  ├─ ExFakePlayerMod.java            main class (commands/tick/lifecycle/TickControl hookup)
│  ├─ api/                            public API (spawn/remove/get/list/runScript/ActionResult/FakeKey/event)
│  │  └─ test/                        test extension SPI (ExFakePlayerTestPlugin/TestExtensions/TestContext/event)
│  ├─ asm/                            Forge coremod (ExFakePlayerCorePlugin + MinecraftServerTransformer)
│  ├─ command/CommandEfp.java         /efp flat command tree (incl. tick/events/trigger/snapshot/stop)
│  ├─ network/NetworkHandler.java     SimpleNetworkWrapper channel (render/compare messages)
│  ├─ server/
│  │  ├─ FakePlayerManager            registry + spawn/remove
│  │  ├─ FakePlayerController         player facade (tick/scheduler/history/snapshot)
│  │  ├─ SimulatedNetworkManager      simulated client connection (clientbound capture/teleport ack/fault injection/packet semantics)
│  │  ├─ RenderRequests               server → client render/compare request table
│  │  ├─ tick/TickControl             tick state machine and ASM injection hook (freeze/step/rate/sprint/stop/status)
│  │  ├─ event/                       EventLog + ServerEventLogger (Forge event listeners)
│  │  ├─ action/                      keys(ActionPack)/actions/mining/GUI/vehicles/fixtures/scheduler/random/Packets factories/
│  │  │                               SelectorUtil/RegionTemplates/WorldTriggers/Navigation
│  │  ├─ dump/DumpService             NBT/inventory/persistent data/memory dump
│  │  ├─ plugin/PluginManager         test plugin registry (ServiceLoader + Forge event)
│  │  └─ script/                      DSL parser(AST/jumps/include/fork)/runner/manager + SnapshotStore region snapshots
│  └─ client/                         auto-join, off-screen views, visual compare, OBJ export (not runtime-verified)
├─ examples/                          smoke112 / full112 / lang112 / skip112 regression scripts + features/ (P0+P1 feature scripts)
├─ _test/                             rcon.cjs / run_suite.cjs / run_regression.sh / run_feature_pack.sh
└─ server/                            dedicated 1.12.2 Forge test server (config + mods + world)
```
