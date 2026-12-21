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
| Scripting | Line-based DSL with variables (`set/calc/capture`, `${var}`, `${tick}`, `${rand:min:max}`), `loop`, `if/elif/else`, `while`, `break/continue`, `include`, `fork/join`, `waituntil`, event & packet assertions, `/efp script run` |
| Tick control | Mixin on `MinecraftServer`: `freeze/unfreeze/step <n>/rate <tps>/sprint/unsprint/stop/status` (freeze the world while scripts keep running, step tick-by-tick, change TPS, sprint as fast as possible) + script `wait <n> fast` |
| ActionPack | `key <key> once|continuous|interval <ticks>` (e.g. `key attack continuous`, `key use interval 5`), `stop` (releases keys, cancels hold/press/interval tasks, aborts mining/use), `drop mainhand|offhand|slot:<0-40> [all]`, `jump`, `wakeup` |
| Server event log | NeoForge event listener → ring buffer (join/leave/respawn/dimension/hurt/death/block_break/block_place/use_block/use_item/interact_entity/attack_entity/pickup/container_open/close/chat/advancement/trade/sleep); `clearevents`, `waituntil event`, `assert event <type> [count <op> <n>] [contains <text>]`, `capture <var> event <type> count|last [field]`, `/efp events` |
| Client packet assertions | Simulated client records title/subtitle/actionbar/sound/particle/bossbar/screen/game_event semantically plus per-packet-type counts; `bot assert title|subtitle|actionbar|screen|sound|particle|bossbar|packet ...`, `capture ... title|lastsound|pkt:<Packet>`, `bot packets clear|status` |
| Spawn options | `spawn <name> [at x y z] [facing yaw [pitch]] [in <gamemode|dimension>]` (legacy `spawn <name> <pos>` and `~` relative coords still work) |
| P1 assertion / observation library (GameTest style) | `assert blockstate <x y z> prop=value...`, `assert blocktag`, `assert redstone [dir]`, `assert item <id|*> count|exists|notexists [near x y z [r]]`, `assert containerempty` / `assert containercontains <x y z> <id> [count op n]`, `assert entity <sel> count|health|holding|inventory|nbt|touching`, `assert snapshot <name> [same|diff <n>]`, `assert mspt <op> <v>`; player `assert effect/attribute/score/advancement`; captures `inv`, `effect:/effectamp:/attr:/score:/adv:`, `raycast`, `mspt/tps`, `e:<sel> nbt <path>`; `assert var <name> contains <text...>` |
| P1 fixtures & deterministic triggers | `fixture save/paste` (block states + block-entity NBT templates, in place or `at <x y z>`), `fixture box` (hollow shell, barrier by default), `fixture clearitems [radius]`, `fixture playerstate save|restore` (position/inventory/effects/gamemode); `trigger randomtick|tiletick|blockevent|update|removeentity`; `snapshot save/clear/list` + `assert snapshot <name> [same|diff <n>]`; commands `/efp trigger`, `/efp snapshot` |
| P1 server-side navigation | `goto <x y z> [tol <d>] [timeout <ticks>]` (A* grid: flat walk / step up 1 / drop ≤3), `follow <selector> [distance] [timeout]`, `collect <itemId|nearest> [radius] [timeout]`, `lookat entity <selector> [eyes|feet|closest]`, `raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]`; drives real server physics tick by tick via `zza/yaw/jumping`; `stop` cancels navigation |

---

## Requirements & build

- JDK 21, ModDevGradle `2.0.144`, NeoForge `21.1.249` (Minecraft 1.21.1); tick control uses NeoForge's built-in Mixin (`exfakeplayer.mixins.json` at resource root, registered via `[[mixins]]` in `neoforge.mods.toml`)
- `org.gradle.java.home` is intentionally not pinned in this repository — point Gradle at a JDK 21 (e.g. add `org.gradle.java.home=<path-to-jdk21>` to `gradle.properties` locally).

```bash
./gradlew build          # -> build/libs/exfakeplayer-1.21.1-0.3.0.jar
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

Expected: `STATE: COMPLETED successes=40 failures=0` in `run/exfakeplayer/scripts/results/selftest_1.log`.

### Feature regression (P0: tick control / ActionPack / control flow / events + packets; P1: assertion library / fixtures + triggers / navigation)

```bash
_test/run_feature_pack.sh
# copies examples/features/*.exfp and runs sequentially:
#   P0: tick_control / action_pack / control_flow / events_packets
#   P1: p1_asserts / p1_fixtures / p1_navigation
# env: RCON_PORT (default 25575), EFP_SERVER_DIR (default run)
```

Measured (`1.21.1-0.3.0`, 2026-12-21, NeoForge 21.1.249 dev server + RCON 25578):

| Script | Result | Coverage |
| --- | --- | --- |
| `tick_control.exfp` | **PASS 28/28** | `tick freeze` (0 movement in 10 ticks) → `tick step 5` (0.32 blocks) → `tick rate 10/20` → `tick sprint` 200 ticks → `wait 100 fast` (restores sprint) → `tick stop` |
| `action_pack.exfp` | **PASS 52/52** | `drop all/offhand/slot:9 all`; `key attack continuous` (events `attack_entity`/`hurt`) + `stop`; `key use once` / `key use interval 4` on a lever (`use_block`); no events after `stop`; `mine` → `block_break`; chat echo |
| `control_flow.exfp` | **PASS 21/21** | runtime `loop` + `break/continue`, `while`, `if/elif/else`, `not`, `include flow_helper.exfp`, `fork mover { }` + `join`, nested `fork/join` |
| `events_packets.exfp` | **PASS 62/62** | `/title`, `/playsound`, `/bossbar`, chest screen, gamemode change → semantic packet asserts + `capture`; `pickup`/`chat`/`join`/`leave`/`block_place` events; `spawn ... in the_nether in creative facing ...` |
| `p1_asserts.exfp` | **PASS 102/102** | `assert blockstate/blocktag/redstone/item/containerempty/containercontains/container/entity` (`count/health/holding/inventory/nbt/touching`), player `assert effect/attribute/score/advancement`, `capture inv/effect:/effectamp:/attr:/score:/adv:/mspt/tps`, `assert mspt` |
| `p1_fixtures.exfp` | **PASS 123/123** | `fixture save/paste [at]` (chest contents + stairs state), `fixture box`, `fixture clearitems`, `fixture playerstate save|restore` (position/inventory/effects/gamemode), `snapshot save/same/diff/clear`, `trigger randomtick/tiletick/blockevent/update/removeentity` |
| `p1_navigation.exfp` | **PASS 76/76** | `goto` flat (28t) / step-up (7t) / drop (9t), `follow` sheep, `collect` diamond + auto pickup, `lookat entity ... eyes`, `capture raycast` + `raycast` action |

Regression (same 1.21.1 dev server run): built-in `efp selftest` 40/0; `demo.exfp` (25), `gui_advanced.exfp` (22), `pass_demo.exfp` (2), `net_fault.exfp` (23), `smoke121.exfp` (15), `wudao_smoke.exfp` (20), `wudao_boss.exfp` (10); `examples/yvanchuxiuzhen121/` — `fabao_upgrade` (84), `fabao_skills` (121), `fabao_skill_p02` (55), `fabao_liandan` (33), `lianqi_assert` (30), `fixture_smoke` (24) all PASS (`plugin_demo.exfp` requires the plugin-demo plugin jar and is not in the default `run_regression.sh` list).

---

## Commands (`/exfakeplayer`, alias `/efp`)

All commands require permission level 2. Fake-player names are tab-completed.

```
/efp spawn <name> [x y z | at x y z] [facing yaw [pitch]] [in <gamemode|dimension>]
                                     spawn a fake player (legacy `spawn <name> <pos>` and `~` relative coords still work)
/efp remove <name> | list | info <name> | pos <name>
/efp diag <name>                     runtime diagnostics (tick/entity tracking/game mode counters)
/efp menu <name> | recipecheck <name>

/efp tick [freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status]
                                     time control: freeze the world (scripts keep running) / step / set TPS(1-10000) / sprint / reset
/efp events [list [<type>] | clear | <type>]    inspect / clear the server event log
/efp trigger randomtick <x y z> [times] | tiletick <x y z> <blockId|auto> [delay]
            | blockevent <x y z> <blockId|auto> <eventId> <eventParam>
            | update <x y z> [block|state|light] | removeentity <selector>
                                     deterministic world triggers: random tick / scheduled block tick / block event / updates / discard non-player entities
/efp snapshot save <name> <from> <to> | list | clear <name>
                                     block-state + block-entity NBT snapshot (in memory, cleared on restart; max 262144 blocks)

/efp key <name> <tap|press|hold|down|up> <key> [times] [interval]
    keys: forward/back/left/right/jump/sneak/sprint/attack/use/drop/drop_all/swap_offhand/swing
/efp key <name> <key> <once|continuous|interval <ticks>>    ActionPack style (e.g. attack continuous / use interval 5)
/efp stop <name>                     stop all continuous actions, held keys, interval tasks, mining and item use
/efp look <name> <yaw> <pitch>
/efp lookat <name> <x y z> | lookat <name> entity <selector> [eyes|feet|closest]
/efp move <name> <x y z>
/efp mine <name> [x y z]             full breaking flow (crosshair target when omitted)
/efp use <name> [holdTicks]           use item in air / at crosshair; holdTicks = hold duration
/efp useon <name> <x y z> [face]     use item / right-click on a block
/efp attack <name> [entity]          attack crosshair target or named entity (name/UUID/type)
/efp interact <name> [entity]        right-click entity
/efp interactat <name> [entity] [rx ry rz]   right-click with exact hit point (horse/llama gear, armor stand, boat)
/efp slot <name> <0-8>
/efp drop <name> [mainhand|offhand|slot:<0-40>] [all]   drop mainhand/offhand/slot (0-8 hotbar, 9-35 main, 36-39 armor, 40 offhand)
/efp swap <name> | swing <name>
/efp chat <name> <message...>        broadcast chat as the player (posts ServerChatEvent)
/efp cmd <name> <command...>         run a command as the player (feedback is returned)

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
loop 3 as i {                      # runtime loop, supports break/continue
    calc acc ${acc} + 2
    demo_bot chat iter ${i}
}
assert var acc 6
capture px demo_bot x
capture pz demo_bot z
demo_bot assert pos ${px} 200 ${pz} 0.5

# control flow & concurrency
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
include helper.exfp                # expanded at parse time (same scripts dir)
fork worker {                      # concurrent branch: independent runner from the next tick
    wait 10
    demo_bot key down forward
}
join worker timeout 100            # waits for the branch; a failed branch fails the main script

# tick control
tick freeze
tick step 5
tick unfreeze
wait 100 fast                      # sprint through 100 ticks, then restore the previous sprint state
tick stop                          # reset (running, 20 TPS, no freeze/sprint)

# events & packet assertions
clearevents
waituntil event pickup count >= 1 timeout 60
assert event hurt count >= 1 contains demo_bot
demo_bot assert title Victory!
demo_bot assert sound ui.button.click
demo_bot assert packet ClientboundGameEventPacket count >= 1
capture evn event attack_entity count
capture ttl demo_bot title

# P1: GameTest-style asserts / captures / fixtures / triggers / snapshots / navigation
assert blockstate 4 200 4 facing=east half=bottom
assert blocktag 5 200 5 minecraft:mineable/pickaxe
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
demo_bot fixture save tpl1 4 200 4 5 200 5  # region template (blocks + block-entity NBT)
demo_bot fixture paste tpl1 at 0 203 0
demo_bot fixture box 3 203 3 5 205 5          # hollow barrier shell (optional blockId)
demo_bot fixture clearitems 32
demo_bot fixture playerstate save ps0
demo_bot fixture playerstate restore ps0
snapshot save snap1 0 203 0 1 203 1
demo_bot assert snapshot snap1 diff 1
snapshot clear snap1
demo_bot trigger randomtick 6 201 6 5        # run 5 block random ticks now
demo_bot trigger tiletick 5 200 1 auto 0     # schedule a block tick (delay ticks)
demo_bot trigger blockevent 4 200 2 auto 1 1 # block event (e.g. chest open/close)
demo_bot trigger update 4 200 2 light
demo_bot trigger removeentity @e[tag=trash]
demo_bot goto 5.5 200 5.5 tol 0.6 timeout 160
demo_bot follow @e[tag=pet,limit=1] 1.2 timeout 120
demo_bot collect minecraft:diamond 8 timeout 120
demo_bot lookat entity @e[tag=pet,limit=1] eyes
demo_bot raycast 4.5 201.5 2.5 4.5 198.5 2.5

# conditional wait (polls every tick, default 600t timeout)
demo_bot waituntil pos 10 64 10 1.0 timeout 200
waituntil block 10 63 5 minecraft:stone timeout 100
waituntil demo_bot alive timeout 100
log tick=${tick} rand=${rand:1:100}
```

Statements:
- Global: `spawn <name> [at x y z] [facing yaw [pitch]] [in <gamemode|dimension>]`, `despawn`, `wait <ticks> [fast]`, `say`, `log`, `stop`, `server <cmd>`, `require mod <modId>`, `tick <freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status>`, `clearevents` (or `events clear`), `trigger <randomtick|tiletick|blockevent|update|removeentity> ...`, `snapshot save <name> <x1 y1 z1> <x2 y2 z2> | snapshot clear <name> | snapshot list`, `assert block <x y z> <id>`, `assert var <name> <expected>` / `assert var <name> <op> <value>` / `assert var <name> contains <text...>`
  - `require mod <modId>`: if the mod is absent the run finishes as `SKIPPED` (CI treats it as skipped, not failed)
  - `wait <ticks> fast`: enables sprint until N ticks elapsed, then restores the previous sprint state (also restored when the script ends/stops)
  - `trigger` and `snapshot` are global statements; `bot trigger ...` is also accepted (runs in that bot's level)
- Control flow & concurrency (compiled to jump instructions; `} elif {` / `} else {` on one line is supported)
  - `if <cond> { } elif <cond> { } else { }`, `while <cond> { }`, `loop <count> [as <var>] { }` (runtime counter loop; count may be a `${var}`)
  - `break` / `continue` inside loops; more than 200000 backward jumps is treated as an infinite loop and fails
  - `include <file>`: expands another script from the scripts dir at parse time (max depth 8, circular include is an error)
  - `fork <label> { ... }` starts a concurrent branch (own runId/result files/pc, a snapshot copy of the parent's variables — branch variable changes do not flow back; the world and fake players are shared); `join <label> [timeout <ticks>]` waits (default 600 ticks): only `COMPLETED` without failures passes, otherwise the main script fails; branches left unjoined are stopped when the main script finishes
  - Conditions use the `waituntil` grammar (`var`/`block`/`blocknbt`/`entity`/`container`/`event` or `<player> <assert condition>`) and support a leading `not`
- Variables: `set`, `calc` (arithmetic `+ - * / %`, parentheses), `capture <var> <player> <field>`
  - capture fields: `x/y/z/yaw/pitch/health/food/xp/selectedslot/vehicle/dimension/gamemode`, `slot:<item>`, `count:<item>`, `state:<snapshotKey>`, `pd:<persistentDataKey>`, `cap:<attachmentNameContains>.<field>` (matches registry key, data class or interface; getter first)
    - P1 player fields: `inv` (deterministic compact JSON, e.g. `{"selected":0,"slots":{"0":"minecraft:apple x5"}}`), `effect:<effectId>` (remaining ticks), `effectamp:<effectId>` (-1 when absent), `attr:<attributeId>` (current value), `score:<objective>`, `adv:<advancementId>` (`1`/`0`)
    - server captures: `capture <var> mspt` (average over last 100 ticks), `capture <var> tps` (estimated from MSPT), `capture <var> raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]` (`blockId@x,y,z/face` or `miss`)
    - client packet semantics: `title`, `subtitle`, `actionbar`, `screen` (menu registry id, e.g. `minecraft:generic_9x3`), `lastsound`, `lastparticle`, `lastbossbar`, `bossbar` (current boss bar names, comma separated), `pkt:<PacketSimpleName>` (received count since spawn or `packets clear`)
  - capture events: `capture <var> event <type> count`, `capture <var> event <type> last [summary|tick|<data field>]`
  - substitution: `${name}` (undefined fails the script), `${tick}`, `${rand:min:max}`
- World/event observation (no `/data get` needed):
  - `capture <var> e:<selector> health|alive|type|name|x|y|z|nbt <nbtPath>|effect:<effectId>|effectamp:<effectId>` — vanilla target selectors like `@e[tag=boss,limit=1]`; `effect:` returns remaining ticks (0 if absent), `effectamp:` the amplifier (-1 if absent); `nbt <path>` reads the `saveWithoutId` entity tag
  - `capture <var> block <x> <y> <z> <nbtPath>` — block-entity NBT including `NeoForgeData`, dot keys and `[n]` list indices, e.g. `NeoForgeData.craftSuccess`, `Items[0].id`
  - `capture <var> container <x> <y> <z> <slot>` — item id in a container slot (`minecraft:air` when empty)
  - `assert entity <selector> exists|notexists|count <op> <n>|health <op> <v>|effect <effectId> <op> <ticks>|holding <itemId|offhand:<itemId>>|inventory <itemId> [minCount]|nbt <nbtPath> [<op>] <value>|touching <x> <y> <z>` — failure messages always print the actual value; `inventory` supports players and `InventoryCarrier` (villagers etc.); `touching` tests entity AABB vs block collision shape
  - `assert blockstate <x> <y> <z> <prop=value> [prop=value ...]` — validates block-state properties (failures list available properties/values)
  - `assert blocktag <x> <y> <z> <blockTagId>` — block tag membership (e.g. `minecraft:mineable/pickaxe`)
  - `assert redstone <x> <y> <z> [<direction>] <op> <power>` — best neighbor signal without a direction; with a direction the signal that neighbor emits into this position
  - `assert item <itemId|*> count <op> <n> [near <x> <y> <z> [radius]]` / `assert item <itemId|*> exists|notexists [near ...]` — total item count on item entities (whole level by default, `near` radius defaults to 8)
  - `assert containerempty <x> <y> <z>` / `assert containercontains <x> <y> <z> <itemId> [count <op> <n>]` (default `count >= 1`, summed across slots)
  - `assert snapshot <name> [same|diff <n>]` — compares against `snapshot save` (block states + block-entity NBT per position, reports up to 8 diff samples)
  - `assert mspt <op> <value>` — average MSPT over the last 100 ticks
  - `assert blocknbt <x> <y> <z> <nbtPath> [<op>] <value>` — numeric compare when both sides parse as numbers, else `= == != contains`
  - `assert container <x> <y> <z> <slot> <itemId|empty>`
  - `assert event <type> [count <op> <n>] [contains <text...>]` — default count >= 1; `contains` must be last (substring match on event summaries); also usable in `waituntil event ...`
  - Note: world/server-only assertions (`item`/`container`/`containerempty`/`containercontains`/`blockstate`/`blocktag`/`redstone`/`snapshot`/`mspt`/`entity`/`event`/`blocknbt`/`var`) work both as top-level `assert ...` and prefixed with `<bot> assert ...`
  - `assert render [player] <view> <baseline> <threshold>` — off-screen view render + baseline diff (see "Visual regression"); a missing baseline is recorded automatically
  - Event types (counted since the last `clearevents`, last 1024 entries kept in a ring buffer): `join`, `leave`, `respawn`, `dimension`, `hurt`, `death`, `block_break`, `block_place`, `use_block`, `use_item`, `interact_entity`, `interact_entity_at`, `attack_entity`, `pickup`, `container_open`, `container_close`, `chat`, `advancement`, `trade`, `sleep`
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
  - `fixture save <name> <x1 y1 z1> <x2 y2 z2>` / `fixture paste <name> [at <x y z>]` — save/paste a region template (block states + block-entity NBT; min corner aligned; original position by default; max 262144 blocks; memory only, cleared on restart)
  - `fixture box <x1 y1 z1> <x2 y2 z2> [blockId]` — hollow cuboid shell (defaults to `minecraft:barrier`)
  - `fixture clearitems [radius]` — discard item entities around the bot (default 16, range 1-128)
  - `fixture playerstate save|restore <name>` — save/restore the bot's full player NBT (position/rotation/inventory/effects/health/xp/gamemode); restore explicitly applies `playerGameType` and re-sends selected slot / menu sync
  - `cleanup entities tag:<tag> | type:<entityId> | @e[...]` — discard matching entities (players are skipped)
  - `cleanup blocks <x1> <y1> <z1> <x2> <y2> <z2>` — fill the region with air (max 32768 blocks)
  - `random seed <long>` / `random next <double>` — test-only control of `ServerLevel.random` (vanilla LCG state via reflection, production-safe, no Mixin): `random next 0.9` makes the next `nextDouble()` ≈0.9, so a 20% recipe fails deterministically; `random next 0.01` succeeds
  - `net delay <ticks> [jitter]` / `net reorder <on|off>` / `net clear` / `net status` — simulated client packet delay, jitter and same-tick reordering (clientbound); `net clear` flushes pending
  - `disconnect` / `reconnect` — drop the fake player's connection, or disconnect + re-login with the same UUID/position/game mode to verify playerdata, container and attachment resync
- Conditional wait: `waituntil <player> <condition...> [timeout <ticks>]`, `waituntil block|blocknbt|entity|container|var|event <condition...> [timeout]`, or `<player> waituntil <condition...>`
- Variable assertions: `assert var <name> <expected>` / `assert var <name> <op> <value>` (`> >= < <= = == != <>`), `assert var <name> contains <text...>` (substring match, tokens joined with spaces)
- Player (`<name> <action ...>`): same actions as the commands, plus:
  - ActionPack: `key <key> once|continuous|interval <ticks>`, `stop` (also cancels an active navigation), `drop [mainhand|offhand|slot:<0-40>] [all]`, `jump`, `wakeup`, `packets clear|status`
  - P1 navigation & raycast: `goto <x y z> [tol <d>] [timeout <ticks>]`, `follow <selector> [distance] [timeout <ticks>]`, `collect <itemId|nearest|any|*> [radius] [timeout <ticks>]`, `lookat entity <selector> [eyes|feet|closest]`, `trigger <...>`, `raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]`
  - Player assertions: `assert alive|dead|held <item>|inv <item> [count]|slot <i> <item>|menuslot <i> <item>|cursor <empty|itemId>|menu <name>|health <op> <v>|pos <x y z> [tol]|block <x y z> <id>|cap <name>|riding [type]|notriding|chat <text...>|effect <effectId> [amp <op> <n>] [duration <op> <n>]|attribute <attributeId> <op> <value>|score <objective> <op> <value>|advancement <advancementId>`
  - Client packet assertions: `assert title|subtitle|actionbar <text...>`, `assert screen <idContains>`, `assert sound <idContains> [count <op> <n>]`, `assert particle <idContains> [count <op> <n>]`, `assert bossbar <nameContains>`, `assert packet <PacketSimpleName> [count <op> <n>]`
- Render actions (client must be online): `render [target] [views|obj] [size] [front,left,...]`
- Fail policy: stop at first failure by default; `/efp script run <file> continue` to keep going.

Examples: `examples/features/` (P0: `tick_control.exfp`, `action_pack.exfp`, `control_flow.exfp` + `flow_helper.exfp`, `events_packets.exfp`; P1: `p1_asserts.exfp`, `p1_fixtures.exfp`, `p1_navigation.exfp`, run via `_test/run_feature_pack.sh`), `examples/demo.exfp`, `examples/gui_advanced.exfp` (drag / cursor drop / interactAt), `examples/wait_until_demo/`, `examples/render_test.exfp`, `examples/yvanchuxiuzhen121/fabao_upgrade.exfp` + `fabao_skills.exfp` (P1-6 regression suite), `examples/yvanchuxiuzhen121/fabao_skill_p02.exfp` (useair / sneak / cooldown clear / pdset), `examples/yvanchuxiuzhen121/lianqi_assert.exfp` (block NBT / container slot asserts + blockdata/containerset), `examples/yvanchuxiuzhen121/fixture_smoke.exfp` (fixture/cleanup, idempotent double run), `examples/yvanchuxiuzhen121/plugin_demo.exfp` + `examples/plugin-demo/` (test plugin SPI example mod), `examples/wudao/`, `examples/ci/` (pass/fail/skip demos for the CI runner), `examples/visual/` (baseline-diff demos), `examples/network/net_fault.exfp` (packet delay/reorder + reconnect sync).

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

10. **Tick control (Mixin)**: `MinecraftServerTickMixin` injects only two points — `tickChildren` HEAD (cancels world/entity/block-entity ticking when frozen with no step budget; `ServerTickEvent`, scripts and commands keep running; `TickControl.beginTick()` at `ServerTickEvent.Pre` decides whether fake players tick that tick) and `waitUntilNextTick` HEAD (1.21.1 schedules in nanos via `nextTickTimeNanos / delayedTasksMaxNextTickTimeNanos`: sprint sets `delayedTasksMaxNextTickTimeNanos = Long.MAX_VALUE` and pulls `nextTickTimeNanos` back to `Util.getNanos()`; custom rate paces a private deadline at `1000/rate` ms and rewrites both fields; leaving sprint/custom rate realigns once). Mixin is provided by NeoForge's built-in Mixin: config lives at resource root `exfakeplayer.mixins.json` (`compatibilityLevel: JAVA_21`, no refmap — NeoForge 1.21.1 runs on Mojang official names) and is registered in `neoforge.mods.toml` via `[[mixins]] config = "exfakeplayer.mixins.json"`.
11. **Server event log**: `ServerEventLogger` is auto-registered on the NeoForge game bus via `@EventBusSubscriber(modid = "exfakeplayer")` and listens to `PlayerLoggedInEvent/PlayerLoggedOutEvent/PlayerRespawnEvent/PlayerChangedDimensionEvent/LivingDamageEvent.Post/LivingDeathEvent/BlockEvent.BreakEvent/BlockEvent.EntityPlaceEvent/PlayerInteractEvent.*/AttackEntityEvent/ItemEntityPickupEvent.Post/PlayerContainerEvent.*/ServerChatEvent/AdvancementEvent.AdvancementEarnEvent/TradeWithVillagerEvent/CanPlayerSleepEvent`, recording into `EventLog` (per-server ring buffer of 1024 entries + type counts, cleared by `clearevents`). `hurt` uses `LivingDamageEvent.Post#getNewDamage()` and ignores zero damage; `pickup` uses `ItemEntityPickupEvent.Post#getOriginalStack()` (the stack before pickup); `advancement` uses `AdvancementHolder#id()`; `sleep` is recorded when `CanPlayerSleepEvent#getProblem() == null`. `PlayerActions.chat` posts the NeoForge `ServerChatEvent` manually before broadcasting (cancellable/rewritable), and the simulated client captures `ClientboundPlayerChatPacket` / `ClientboundDisguisedChatPacket` into the chat log.
12. **Client packet semantics**: `SimulatedClient` unpacks bundles, counts every packet type and parses titles/subtitles/actionbar (record accessors `text()`)/clear-titles, sounds (`getSound()` Holder → registry id), particles, boss bars (`ClientboundBossEventPacket#dispatch(Handler)`), opened screens (`BuiltInRegistries.MENU` id, e.g. `minecraft:generic_9x3`) and game events into `packetNotes` (last 256) + `latest*` caches; `packets clear` resets counts and caches.
13. **Script control flow**: `ScriptParser` compiles lines → AST → flat ops with jump targets: `if/elif/else`, `while`, runtime `loop`, `break/continue` become `JUMP` / `JUMP_IF_FALSE` (conditions live in `ScriptOp.cond`, evaluated like `waituntil`, leading `not` supported; >200000 backward jumps fail as an infinite loop); `include` expands at parse time (max depth 8, circular include is an error); `fork <label>` creates an independent `ScriptRunner` via `ScriptManager.startFork` (own runId/results/variable copy, shared branch table for nested forks), `join` polls the branch and propagates failures, and `finish` stops branches still running. A `}` followed by `elif`/`else` on the same line is split during tokenizing.
14. **ActionPack**: `KeySimulator` adds `once` (use = crosshair `useRaycast`, attack = `attackRaycast`), `continuous` (= `down`; attack repeats every 5 ticks, use holds), `interval <ticks>` (scheduler repeat, first run immediate) and `stopAll` (release keys, cancel hold/press/interval/attack tasks, `abortActiveMine`, `endUse`). `PlayerActions.drop(target, all)` uses the real packet for `mainhand` (Q / Ctrl+Q) and mutates the inventory + `Player#drop` (still firing the drop event) for `offhand` / `slot:N`. `SpawnOptions` parses `at/facing/in` (gamemode or dimension) and stays compatible with the old positional syntax and `~` relative coordinates.
15. **P1 assertion/observation library**: `ScriptRunner` adds `TRIGGER` / `SNAPSHOT` ops plus server/player assertions: block states via `Property#getValue` (failures list available properties/values), block tags via `TagKey.create(Registries.BLOCK, ...)` + `BlockState#is`, redstone via `getBestNeighborSignal` / `getSignal(pos.relative(dir), dir)`, item entities counted via `ItemEntity`, containers via `Container`, entity asserts via `EntitySelectorParser(reader, true)` + `CommandSourceStack` (temporarily `withPermission(2)` because fake players have permission 0 and `@e` requires 2) and `saveWithoutId` NBT paths, `touching` via `getCollisionShape().bounds().move(pos)` vs entity AABB; 1.21.1 player APIs: `Holder<MobEffect>` (`BuiltInRegistries.MOB_EFFECT.wrapAsHolder`) + `MobEffectInstance`, `Holder<Attribute>` (`BuiltInRegistries.ATTRIBUTE.getHolder`) + `AttributeInstance#getValue`, `Scoreboard#getOrCreatePlayerScore(ScoreHolder.forNameOnly(name), objective).get()`, `ServerAdvancementManager#get(ResourceLocation)` → `AdvancementHolder` + `PlayerAdvancements#getOrStartProgress(holder).isDone()`. World-only asserts written as `<bot> assert ...` are delegated to the server implementation (`isServerOnlyAssert`). New captures: `inv` (deterministic JSON ordered by container index), `effect:`/`effectamp:`/`attr:`/`score:`/`adv:`, `raycast` (`Level#clip(ClipContext)` with `CollisionContext.empty()`, collider/outline/visual + fluid modes), `mspt`/`tps` (average over non-zero `MinecraftServer#getTickTimesNanos()` samples) and `e:<sel> nbt <path>`.
16. **Fixtures, deterministic triggers, snapshots**: `RegionTemplates` stores `BlockState[]` + `BlockEntity#saveWithFullMetadata(level.registryAccess())`; paste does `level.setBlock(pos, state, Block.UPDATE_CLIENTS)` and then `BlockEntity#loadWithComponents(tag, level.registryAccess())` (rewriting x/y/z) so container contents are restored. `SnapshotStore` compares states and BE NBT (`Objects.equals`) per position and reports sample diffs. `FixtureActions` adds `box` (`setBlockAndUpdate` shell), `clearitems`, and `playerstate` (`ServerPlayer#saveWithoutId` / `Entity#load`, then explicit `GameType.byId(tag.getInt("playerGameType"))` + `setGameMode`, re-send `ClientboundSetCarriedItemPacket`, menu `broadcastChanges`). `WorldTriggers` calls `BlockState#randomTick` (re-reading state every iteration), `Level#scheduleTick`, `Level#blockEvent` (processed next tick by `ServerLevel`, which broadcasts `ClientboundBlockEventPacket` when `triggerEvent` returns true), `updateNeighborsAt`/`updateNeighbourForOutputSignal`/`LightEngine#checkBlock`, and `Entity#discard` skipping players. Templates/snapshots/player states live per server in `IdentityHashMap`s and are cleared on `ServerStoppedEvent`.
17. **Server-side navigation**: `Navigation` runs 4-direction A* on feet block cells (standable = feet+head passable and not fluid/fire/cactus/powder snow, floor has a full collision shape with `maxY ≥ 1` and is not magma/campfire/etc.; flat cost 1, step-up cost 2, drop 1–3 cost 1+0.5×drop; max 8000 expansions, ±6 Y window). Each tick `tickNavigation` runs after `keys.tickPre()` and before `ServerPlayer#doTick()`, writing `zza=1`, target yaw (`yHeadRot`/`yBodyRot` too) and `setJumping(true)` when the waypoint is above the feet or the bot is stuck for 20 ticks on flat ground (the server-side `LivingEntity#aiStep` calls `jumpFromGround` when `jumping && onGround`); a waypoint is reached within 0.35 blocks horizontally and |dy| ≤ 0.85. Stuck 80 ticks / timeout / no path fails; `follow` replans every 10 ticks, `collect` waits in place within 1.15 blocks for pickup (40-tick timeout), and `stop` cancels with a CANCELLED completion while player removal/server stop cancels silently.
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
- Navigation pathfinding assumes full-block terrain: water/lava/fire/cactus/powder snow/magma/campfires are impassable; it does not know slabs/stairs/doors/fences/ladders/boats (the bot fails after 80 stuck ticks). One navigation task per bot at a time (call `stop` or wait before another `goto/follow/collect`); it overwrites `zza/yaw/jumping` every tick and thus conflicts with `key` movement input from the same or forked script; `collect` fails after 40 ticks if the item still has a pickup delay.
- `fixture save/paste` templates, `snapshot` snapshots and `fixture playerstate` states are in memory only (per server instance, cleared on restart); a region is limited to 262144 blocks (64³); snapshot comparison uses full block-entity NBT (`saveWithFullMetadata`), so changing containers/hoppers show up as diffs.
- `fixture playerstate restore` loads player NBT via `Entity#load` and explicitly applies the saved game mode (vanilla only reads `playerGameType` during `PlayerList` login); it does not restore a menu the client had open (it re-sends the selected slot and broadcasts menu contents) and does not reset capability/cooldown caches.
- `trigger randomtick` invokes `BlockState#randomTick` directly (ignores the `randomTickSpeed` gamerule); `trigger blockevent` requires the block event to be processed by `ServerLevel` on the next tick while the block is still the same; `trigger tiletick` only schedules a block tick; `trigger removeentity` discards directly without death/drop handling.
- Fake players default to permission level 0: selector-based resolution (`follow`, `lookat entity`, `cleanup entities @e[...]`) temporarily raises the command source to `withPermission(2)` before `findEntities` without changing the bot's actual OP state.
- Tick control relies on `exfakeplayer.mixins.json` (registered via `[[mixins]]` in `neoforge.mods.toml`) and on `MinecraftServer`'s `nextTickTimeNanos / delayedTasksMaxNextTickTimeNanos` fields; a future NeoForge/Minecraft update that renames or restructures them requires updating `MinecraftServerTickMixin`.
- 1.21.1 script item NBT uses the 1.20.5+ component format: `{Item:{id:"minecraft:diamond",count:3},PickupDelay:32767s}` (`count` is an int, no `Count:3b`/`tag`); prefer the framework's `containerset <x y z> <slot> <item> [count]` action over `/item replace ...`.
- `Connection.channel` injection uses reflection in the dev environment and an AccessTransformer declaration for production jars.

---

## Repository layout

```
1.21.1exfakeplayer/
├─ build.gradle / gradle.properties / settings.gradle   ModDevGradle 2.0.144 + NeoForge 21.1.249 (JDK 21)
├─ src/main/java/com/lisheng/exfakeplayer/
│  ├─ ExFakePlayerMod.java     mod entry (commands/tick/lifecycle/events/plugins)
│  ├─ api/                     public API (spawn/get/execute/ActionResult/events)
│  │  └─ test/                 test plugin SPI (ExFakePlayerTestPlugin/TestExtensions/TestContext/event)
│  ├─ command/                 /efp command tree (incl. tick/events/trigger/snapshot/stop/spawn options)
│  ├─ mixin/MinecraftServerTickMixin   tick control mixin (tickChildren cancel + waitUntilNextTick nanos scheduling)
│  ├─ server/                  manager, controller, simulated client, diagnostics
│  │  ├─ tick/TickControl      tick state machine + command/script entry (freeze/step/rate/sprint/stop/status)
│  │  ├─ event/                EventLog + ServerEventLogger (@EventBusSubscriber NeoForge listeners)
│  │  ├─ action/               keys (ActionPack), actions, mining, GUI, vehicles, fixtures (templates/box/playerstate), scheduler, dispatcher, SpawnOptions, WorldTriggers, Navigation
│  │  ├─ dump/                 NBT/reflection/attachment/memory dumping
│  │  ├─ integration/          optional mod integrations (FabaoIntegration/FabaoTestPlugin)
│  │  ├─ plugin/               test plugin registry (ServiceLoader + NeoForge event)
│  │  └─ script/               DSL parser (AST/jumps/include/fork)/runner/manager, SnapshotStore
│  └─ client/                  client commands, off-screen 5-view renderer, OBJ exporter
├─ src/main/resources/
│  ├─ exfakeplayer.mixins.json   mixin config (registered via [[mixins]] in neoforge.mods.toml)
│  └─ META-INF/...               neoforge.mods.toml (version 1.21.1-0.3.0) + accesstransformer.cfg
├─ examples/                   demo scripts + features/ (P0+P1 regression) + yvanchuxiuzhen integration + wudao + plugin-demo mod
└─ _test/                      RCON test harness (rcon.cjs / run_suite.cjs / run_selftest.sh / run_feature_pack.sh)
```

## License

GPL-3.0. See [LICENSE](LICENSE).
