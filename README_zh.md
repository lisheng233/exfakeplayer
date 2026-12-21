[English](README.md) | **简体中文**

# Ex Fake Player

**面向 1.21.1 NeoForge 开发环境（runServer / runClient）的真实假玩家测试框架。**

包名：`com.lisheng.exfakeplayer` · Mod ID：`exfakeplayer`

每个虚拟玩家都是一个**真实的 `ServerPlayer`**：通过 `PlayerList#placeNewPlayer` 完成完整登录流程，进入 `level.players()`、触发 `PlayerLoggedInEvent`、拥有 stats / advancements / attachments 持久化，对其它模组而言与真人玩家无异。所有操作都通过真实的 Serverbound 数据包处理路径（`ServerGamePacketListenerImpl`）执行。

---

## 功能总览

| 需求 | 实现 |
| --- | --- |
| 真实 player（一个或多个） | 真实 `ServerPlayer` + 模拟客户端连接；`/efp spawn` 可生成任意数量 |
| 模拟人类按键（时长/次数/间隔） | `key tap/press/hold/down/up`，移动键驱动服务端物理，动作键注入数据包 |
| 模拟 GUI 操作（原版） | 真实 `ServerboundContainerClickPacket` → `AbstractContainerMenu#clicked`，支持全部原版菜单槽位操作、2x2/3x3 合成、shift 移动、换位、丢弃、一键配方；另有按钮/重命名/书编辑/示牌/信标/交易/中键选取等文本与按钮类数据包 |
| 创造模式物品栏 | `ServerboundSetCreativeModeSlotPacket`：无需 OP 精确设置槽位物品/数量/SNBT，自动槽位填充（`gamemode` 切换走 `changeGameModeForPlayer`） |
| 载具交互 | 上/下船与矿车（`ServerboundInteractPacket` 骑乘 / 潜行下马），船驾驶模拟（W/S 加减速、A/D 转向）经 `ServerboundMoveVehiclePacket` 权威回传，`ServerboundPaddleBoatPacket` 划桨动画与 `ServerboundPlayerInputPacket` 乘客输入 |
| 完整破坏方块流程 | START_DESTROY_BLOCK → 服务端进度 → 进度满发 STOP_DESTROY_BLOCK（与真实客户端一致） |
| 方块/实体交互 | `useon`（右键方块）、`interact`（右键实体）、`attack`（攻击实体）、`use`（空手/长按使用物品） |
| 死亡重生点击 | `kill` 死亡 → `respawn` 走 `PERFORM_RESPAWN` 点击路径 |
| 真实渲染层/动作导出 | 假人走服务端实体同步，真人客户端可见；客户端 `/efpclient render views` 导出五视图 PNG、`render obj` 导出 OBJ+MTL+皮肤；**服务端脚本/命令可通过自定义网络通道请求已连接客户端执行导出并回传结果**（`/efp render`、脚本动作 `render`） |
| dump 完整状态（含内存） | `/efp dump <name> full/nbt/cap/mem/state/history`，JSON（+SNBT），attachment 反射枚举，JVM 内存与对象字段树 |
| 脚本 | 行式 DSL（`run/exfakeplayer/scripts/*.exfp`），`/efp script run`，支持变量/循环/条件/并发分支/断言/事件/服务器命令 |
| tick 时间控制 | 混入 `MinecraftServer`：`freeze/unfreeze/step <n>/rate <tps>/sprint/unsprint/stop/status`——冻结世界（脚本仍推进）、逐 tick 步进、修改 TPS、无等待快进；脚本 `wait <n> fast` |
| ActionPack 持续动作 | `key <key> once|continuous|interval <ticks>`（如 `key attack continuous`、`key use interval 5`）；`stop` 一键停止全部持续动作/按键/挖掘/使用；`drop mainhand|offhand|slot:<0-40> [all]`；`jump` / `wakeup` |
| 服务端事件日志 | NeoForge 事件监听写入环形日志：join/leave/respawn/dimension/hurt/death/block_break/block_place/use_block/use_item/interact_entity/attack_entity/pickup/container_open/close/chat/advancement/trade/sleep；脚本 `clearevents` / `waituntil event` / `assert event ... [count] [contains]` / `capture ... event <type> count|last [field]`；命令 `/efp events` |
| 模拟客户端包级断言 | 语义化记录 title/subtitle/actionbar/sound/particle/bossbar/screen/game_event，并按包类型计数；脚本 `bot assert title|subtitle|actionbar|screen|sound|particle|bossbar|packet ...`、`capture ... title|lastsound|pkt:<Packet>`、`bot packets clear|status` |
| 脚本控制流与并发 | `if/elif/else`、`while`、`break/continue`（`loop` 运行时执行）、`include`、`fork <label> { }` / `join <label> [timeout N]`；`spawn` 支持 `at / facing / in <gamemode|dimension>` |
| 断言/观测库（GameTest 风格） | `assert blockstate`、`blocktag`、`redstone [dir]`、`item <id|*> count|exists|notexists [near ...]`、`containerempty` / `containercontains`、`entity <sel> count|health|holding|inventory|nbt|touching`、`snapshot <name> [same|diff <n>]`、`mspt`；玩家 `assert effect/attribute/score/advancement`；`capture inv/effect:/effectamp:/attr:/score:/adv:/raycast/mspt/tps`、`e:<sel> nbt <path>`；`assert var <name> contains <text...>` |
| 场景夹具与确定性触发 | `fixture save/paste [at]`（方块状态 + 方块实体 NBT 模板）、`fixture box`、`fixture clearitems`、`fixture playerstate save|restore`；`trigger randomtick|tiletick|blockevent|update|removeentity`；`snapshot save/clear/list`；命令 `/efp trigger`、`/efp snapshot` |
| 服务端寻路导航 | `goto`（A*：平走 / 跳上 1 格 / 下落 ≤3 格）、`follow`、`collect`、`lookat entity [eyes|feet|closest]`、`raycast`；逐 tick 写入 `zza/yaw/jumping` 走真实服务端物理，`stop` 可取消导航 |

---

## 构建与运行

要求：JDK 21、ModDevGradle 2.0.144、NeoForge 21.1.249（Minecraft 1.21.1）。tick 时间控制使用 NeoForge 内置 Mixin（资源根目录 `exfakeplayer.mixins.json`，并在 `neoforge.mods.toml` 的 `[[mixins]]` 注册）。

```bash
cd 1.21.1exfakeplayer

# 构建 mod jar
./gradlew build                     # 产物: build/libs/exfakeplayer-1.21.1-0.3.0.jar

# 启动开发服务器 / 客户端
./gradlew runServer
./gradlew runClient
```

首次运行 `runServer` 前需要：
- `run/eula.txt` 内容 `eula=true`
- `run/server.properties` 建议 `online-mode=false`、`spawn-protection=0`
- 测试框架自身推荐的服务器配置还包括：`max-tick-time=-1`（避免脚本卡顿触发 watchdog）

> 便捷做法：仓库内 `_test/rcon.cjs` 是一个最小 RCON 客户端，`_test/run_selftest.sh` 演示了无头启动服务器 + 执行自测的完整流程（需要 `run/server.properties` 中 `enable-rcon=true`、`rcon.port=25575`、`rcon.password=efptest`）。

### 一键自测

```bash
./gradlew runServer
# 服务器内执行：
/efp selftest
```

自测会：生成假玩家 → 放置平台与方块 → 完整挖掘并断言空气 → 按键移动 → 2x2 背包合成工作台并断言 → 脚本变量/表达式/循环变量/条件等待自校验 → 创造物品（含 SNBT）与套装甲 → 上船/划船/下船 → dump（full/cap/mem）→ 击杀 → 断言死亡 → 点击重生 → 断言存活。结果输出到 `run/exfakeplayer/scripts/results/selftest_1.log`，正常情况下 `STATE: COMPLETED successes=40 failures=0`。

### 特性回归（P0：tick 控制 / ActionPack / 控制流 / 事件与包断言；P1：断言观测库 / 夹具触发 / 导航）

服务端起好后：

```bash
_test/run_feature_pack.sh
# 复制 examples/features/*.exfp 并依次执行：
#   P0: tick_control / action_pack / control_flow / events_packets
#   P1: p1_asserts / p1_fixtures / p1_navigation
# 环境变量：RCON_PORT（默认 25575）、EFP_SERVER_DIR（默认 run）
```

实测（`1.21.1-0.3.0`，2026-12-21，NeoForge 21.1.249 dev 服务端 + RCON 25578）：

| 脚本 | 结果 | 覆盖内容 |
| --- | --- | --- |
| `tick_control.exfp` | **PASS 28/28** | `tick freeze`（假人 10 tick 位移为 0）→ `tick step 5`（位移 0.32 格）→ `tick rate 10/20` → `tick sprint` 200 tick → `wait 100 fast` 自动恢复 sprint → `tick stop` |
| `action_pack.exfp` | **PASS 52/52** | `drop all / offhand / slot:9 all`；`key attack continuous`（`attack_entity`/`hurt` 事件断言）→ `stop`；`key use once` + `key use interval 4`（`use_block`）；`stop` 后不再触发；`mine` → `block_break`；`chat` 回显 |
| `control_flow.exfp` | **PASS 21/21** | 运行时 `loop` + `break/continue`、`while`、`if/elif/else`、`not` 取反、`include flow_helper.exfp`、`fork mover { ... }` + `join`、嵌套 `fork/join` |
| `events_packets.exfp` | **PASS 62/62** | `/title`/`/playsound`/`/bossbar`/开箱/改模式 → 语义包断言与 `capture`；`pickup`/`chat`/`join`/`leave`/`block_place` 事件；`spawn at ... facing ... in the_nether in creative` |
| `p1_asserts.exfp` | **PASS 102/102** | `assert blockstate/blocktag/redstone/item/containerempty/containercontains/container/entity`（`count/health/holding/inventory/nbt/touching`）、玩家 `assert effect/attribute/score/advancement`、`capture inv/effect:/effectamp:/attr:/score:/adv:/mspt/tps`、`assert mspt` |
| `p1_fixtures.exfp` | **PASS 123/123** | `fixture save/paste [at]`（箱子内容 + 楼梯状态）、`fixture box`、`fixture clearitems`、`fixture playerstate save|restore`（位置/背包/效果/游戏模式）、`snapshot save/same/diff/clear`、`trigger randomtick/tiletick/blockevent/update/removeentity` |
| `p1_navigation.exfp` | **PASS 76/76** | `goto` 平地（28t）/ 跳上 1 格（7t）/ 下落（9t）、`follow` 绵羊、`collect` 钻石并自动拾取、`lookat entity ... eyes`、`capture raycast` + `raycast` 动作 |

回归（同一轮 1.21.1 dev 服务端）：内置 `efp selftest` 40/0；`demo.exfp`(25)、`gui_advanced.exfp`(22)、`pass_demo.exfp`(2)、`net_fault.exfp`(23)、`smoke121.exfp`(15)、`wudao_smoke.exfp`(20)、`wudao_boss.exfp`(10)；`examples/yvanchuxiuzhen121/` 的 `fabao_upgrade`(84)、`fabao_skills`(121)、`fabao_skill_p02`(55)、`fabao_liandan`(33)、`lianqi_assert`(30)、`fixture_smoke`(24) 全部 PASS（`plugin_demo.exfp` 需额外安装 plugin-demo 插件 jar，不在 `run_regression.sh` 默认列表）。

---

## 命令参考（`/exfakeplayer`，别名 `/efp`）

所有命令需要 OP（权限等级 2）。伪玩家名参数均支持 Tab 补全。

```
/efp spawn <name> [x y z | at x y z] [facing yaw [pitch]] [in <gamemode|dimension>]
                                     生成假玩家（兼容旧的 spawn <name> <pos> 写法；~ 相对坐标可用）
/efp remove <name>                   移除假玩家（保存数据并退出）
/efp list                            列出全部假玩家
/efp info <name>                     玩家状态快照
/efp diag <name>                     运行时诊断（tick/实体追踪/游戏模式内部计数）
/efp pos <name>                      位置/视角
/efp menu <name>                     当前打开菜单与槽位快照
/efp recipecheck <name>              合成菜单诊断（网格内容/配方匹配/结果槽）

/efp tick [freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status]
                                     时间控制：冻结世界（脚本仍推进）/ 步进 / 修改 TPS(1-10000) / 无等待快进 / 全部复位
/efp events [list [<type>] | clear | <type>]   查看/清空服务端事件日志与计数
/efp trigger randomtick <x y z> [times] | tiletick <x y z> <blockId|auto> [delay]
            | blockevent <x y z> <blockId|auto> <eventId> <eventParam>
            | update <x y z> [block|state|light] | removeentity <selector>
                                     确定性世界触发：立即随机刻 / 调度方块计划刻 / 触发方块事件 / 发射更新 / 移除非玩家实体
/efp snapshot save <name> <from> <to> | list | clear <name>
                                     区域方块状态 + 方块实体 NBT 快照（内存，重启清空；单次上限 262144 格）

/efp key <name> <tap|press|hold|down|up> <key> [times] [interval]
    key: forward/back/left/right/jump/sneak/sprint/attack/use/drop/drop_all/swap_offhand/swing
/efp key <name> <key> <once|continuous|interval <ticks>>   ActionPack 风格：单次 / 持续（如 attack continuous）/ 周期（如 use interval 5）
/efp stop <name>                     停止全部持续动作、按键、interval 任务、挖掘与物品使用
/efp look <name> <yaw> <pitch>
/efp lookat <name> <x y z> | lookat <name> entity <selector> [eyes|feet|closest]
/efp move <name> <x y z>
/efp mine <name> [x y z]             完整破坏流程（不指定坐标则用准星目标）
/efp use <name> [holdTicks]          空手/准星使用物品；holdTicks 表示长按
/efp useon <name> <x y z> [face]     对指定方块使用物品/右键
/efp attack <name> [entity]          准星或指定实体（名称/UUID/类型）攻击
/efp interact <name> [entity]        右键实体
/efp interactat <name> [entity] [rx ry rz]   带精确命中点的右键（马/羊驼装备、盔甲架、船）
/efp slot <name> <0-8>
/efp drop <name> [mainhand|offhand|slot:<0-40>] [all]   丢弃主手/副手/指定背包槽（0-8 快捷栏、9-35 背包、36-39 盔甲、40 副手）
/efp swap <name> | swing <name>
/efp chat <name> <message...>        以玩家身份广播聊天
/efp cmd <name> <command...>         以玩家身份执行命令（反馈会回传）

/efp openmenu <name> <inventory|crafting>
/efp openblock <name> <pos>          真实右键方块打开容器（箱子/熔炉/工作台等）
/efp recipe <name> <recipeId>        一键配方（RecipeBook 放置）
/efp recipe <name> shift <recipeId>  一键配方并全部合成
/efp click <name> <slot|find:item|-999> [mode]
    mode: left/right/shift/throw/throw_all/pickupall/offhand/clone/swap[:0-8]
    槽位 -999 = 点击界面外（左键丢光标整组，右键丢一个）
/efp drag <name> <slots 如 1,2,3 或 1-9> [left|right|middle]   GUI 拖拽分配（QUICK_CRAFT）
/efp clickitem <name> <mode> <item>  按物品查找并点击
/efp find <name> <item>              在菜单中查找物品槽位
/efp close <name>

/efp kill <name> | respawn <name>
/efp gamemode <name> <survival|creative|adventure|spectator>
/efp creative give <name> <itemId> [count] [snbt...]          创造模式给物品（自动槽位，无需 OP）
/efp creative set <name> <slot 1-45> <itemId> [count] [snbt...] 设置创造槽位；itemId 为 air 清空
/efp ride <name> [entity]             上最近载具（船/矿车优先）或指定实体
/efp dismount <name>                  下马/下船（潜行按键 → wantsToStopRiding 路径）
/efp dump <name> [full|nbt|cap|mem|state|history]
/efp render <name> [views|obj] [size]  请求已连接的 runClient 渲染该玩家并回传结果
/efp run <name> <action ...>         万能动作通道（与脚本动作语法一致）
/efp script run <file> [continue] | list | status | stop <runId>
/efp selftest
```

扩展 GUI 动作（通过 `/efp run` 或脚本调用，覆盖原版文本/按钮类界面）：

```
run <name> button <buttonId>                     附魔台等级/织布机图案/切石机选项等菜单按钮
run <name> rename <text...>                      铁砧重命名（AnvilMenu 打开时）
run <name> editbook <hotbarSlot> <pages...>      书与笔编辑（页面可用 | 分隔）
run <name> sign <x y z> <front|back> <lines...>  告示牌文本
run <name> beacon <effectId|none> [secondary]    信标效果
run <name> trade <index>                         村民交易选择
run <name> pickitem <inventorySlot>              中键选取物品
run <name> gamemode <mode>                       切换游戏模式
run <name> creativegive <itemId> [count] [snbt...]    创造模式给物品
run <name> creativeset <slot 1-45> <itemId> [count] [snbt...]  创造槽位设置（air 清空）
run <name> ride [entity]                         上载具
run <name> dismount                              下载具
run <name> vehiclemove <x y z>                   手动把载具瞬移到坐标（走载具移动包）
run <name> paddle <left> <right>                 划桨动画
```

创造槽位 `1-45` 为 InventoryMenu 编号：1-4 合成格、5-8 盔甲、9-35 背包、36-44 快捷栏、45 副手。
SNBT 示例：`creative give bot minecraft:diamond_sword 1 {display:{Name:'{"text":"Test"}'}}`。

客户端本地命令（需在客户端执行）：

```
/efpclient render views <player> [size] [front,left,back,top,iso,...]
/efpclient render obj <player>
/efpclient render list
```

**服务端脚本/命令触发客户端渲染（闭环）**：当有真实客户端（runClient）在线时，服务端可发起渲染请求：

```
/efp render rendertarget          # 默认 views 512
/efp render rendertarget obj      # OBJ+MTL+皮肤
/efp render rendertarget views 384
```

脚本同样可用（异步等待客户端回传，超时 20 秒）：

```text
rendertarget render views 512
rendertarget render obj
```

无真实客户端时请求会立即失败并提示；客户端渲染完成后结果（含导出文件路径）回传给命令者/脚本日志。

自动化客户端连接（客户端使用独立 `runClient/` 工作目录；为避免 NeoForge 握手在客户端启动早期超时，客户端会先进入主菜单，稳定约 20 秒后自动连接）：

```bash
# 自动连接本机服务器但不自动渲染（配合服务端 /efp render 测试）
EFP_CLIENT_AUTOJOIN=1 ./gradlew runClient

# 自动连接并渲染指定假人后退出（CI 用）
EFP_CLIENT_TEST_PLAYER=rendertarget ./gradlew runClient

# 自定义连接地址（默认 127.0.0.1:25565）
EFP_CLIENT_AUTOJOIN=1 EFP_CLIENT_TARGET="[::1]:25565" ./gradlew runClient
```

实测闭环：客户端加入后，服务端 `/efp render <假人>` 与脚本动作 `render` 均能完成渲染并把结果/文件路径回传（脚本日志示例：`OK: client render done: rendered 5 views into .../renders/rendertarget_...`）。

输出目录：`<客户端 gameDir>/exfakeplayer/renders/<player>_<时间戳>/`（开发环境即 `runClient/exfakeplayer/renders/`）
- `front.png / left.png / back.png / top.png / iso.png`：512（可调）透明背景多视图
- `model.obj / model.mtl / skin.png`：可导入 Blender 的玩家模型（264 顶点 / 66 面，含帽子/外套/袖/裤层）

自动化渲染验证（无需手动输入命令）：

```bash
# 服务器侧先生成假玩家：
/efp spawn rendertarget 0 -59 0
# 然后启动客户端（自动连接本机服务器、渲染 rendertarget、导出后退出）：
EFP_CLIENT_TEST_PLAYER=rendertarget ./gradlew runClient
```

---

## Java API

```java
import com.lisheng.exfakeplayer.api.*;

// 生成
ActionResult r = ExFakePlayerApi.spawn(server, "bot1", server.overworld(), new Vec3(0, 65, 0));

// 获取句柄
ExFakePlayerApi.get(server, "bot1").ifPresent(bot -> {
    bot.look(0, 0);                              // 朝向 +Z
    bot.holdKey(FakeKey.FORWARD, 40);            // 按住 W 40 tick
    bot.execute("mine 10 63 5", result ->        // 异步挖掘，完成回调
            LOGGER.info("mine result: {}", result.message()));
    bot.execute("click find:minecraft:stone left");
    bot.dump("cap");
});

// 事件（NeoForge 游戏事件总线）
NeoForge.EVENT_BUS.addListener((FakePlayerActionEvent e) ->
        LOGGER.info("{} -> {} = {}", e.getPlayerName(), e.getAction(), e.getActionResult()));
```

`execute()` 支持与命令/脚本完全一致的动作语法，返回 `ActionResult`（SUCCESS / STARTED / FAILED / CANCELLED + data）。

---

## 测试扩展 SPI（插件）

其他模组无需修改本框架源码，即可通过 `com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin` 扩展
动作/断言/capture/夹具。加载方式（可同时使用，按 `id()` 去重）：

- **NeoForge 事件**：在 `NeoForge.EVENT_BUS` 监听 `ExFakePlayerTestPluginEvent`
  （在 `ServerStartingEvent` 阶段发布一次，早于任何命令/脚本执行）：
  ```java
  @Mod.EventBusSubscriber(modid = "mymod", bus = Mod.EventBusSubscriber.Bus.FORGE)
  public final class MyEvents {
      @SubscribeEvent
      public static void onTestPlugins(ExFakePlayerTestPluginEvent event) {
          event.register(new MyTestPlugin());
      }
  }
  ```
- **ServiceLoader**：在 jar 内提供
  `META-INF/services/com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin`，内容为实现类全限定名
  （public 无参构造器）。

插件在 `TestExtensions` 上注册：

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
              // args = [player, op, value]；服务器级断言时 ctx.player() 为 null
              return ActionResult.success("ok");
          })
         .fixture("mymodmark", (ctx, args) -> ActionResult.success("fixture done")); // fixture mymodmark
    }
}
```

内置动作/断言/夹具优先；插件建议使用带命名空间的名字（如 `mymod:xxx`）避免冲突。
`examples/plugin-demo/` 是一个完整可构建的示例插件 mod（同时用事件与 ServiceLoader 注册动作/capture/断言/夹具）；
`fabaokuozhan` 联调本身就是该 SPI 的一个插件（`fabaobind/fabaounbind/fabaostatus`、`fabao:stage`、
`assert fabao stage ...`），模组未安装时自动跳过。

构建示例（需要 `examples/yvanchuxiuzhen/README.md` 中说明的 official 映射 dev jar）：

```bash
JAVA_HOME=<JDK17> ./gradlew -p examples/plugin-demo jar
# 然后把 examples/plugin-demo/build/libs/efp-plugin-demo-0.1.0.jar 复制到 <server>/mods/
```

---

## 脚本 DSL

脚本目录：`<serverDir>/exfakeplayer/scripts/`，扩展名 `.exfp`。运行时结果写入 `scripts/results/<runId>.log`。

```text
# 注释
despawn demo_bot
spawn demo_bot at 2 200 2          # 指定坐标生成
wait 20                            # 等待 20 tick
server gamemode survival demo_bot  # 服务器控制台执行原版命令
server fill 0 199 0 4 199 4 minecraft:stone
demo_bot move 2.5 200 2.5
demo_bot mine 2 200 0              # 完整破坏流程（等待完成）
demo_bot assert block 2 200 0 minecraft:air
demo_bot key hold forward 10
demo_bot dump full

# 变量与表达式
set acc 0
loop 3 as i {                      # 循环变量 i = 0,1,2（运行时执行，支持 break/continue）
    calc acc ${acc} + 2            # 四则运算：+ - * / % 与括号
    demo_bot chat iter ${i}
}
assert var acc 6                   # 变量断言（数值容错比较）
capture px demo_bot x              # 读取玩家字段到变量
capture pz demo_bot z
demo_bot assert pos ${px} 200 ${pz} 0.5

# 流程控制 / 并发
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
include helper.exfp                # 解析期展开同目录脚本
fork worker {                      # 并发分支：独立运行实例，从下一 tick 起推进
    wait 10
    demo_bot key down forward
}
join worker timeout 100            # 等待分支结束；分支失败则主脚本失败

# 时间控制
tick freeze                        # 世界暂停（脚本仍按服务器 tick 推进）
tick step 5                        # 逐 tick 放行 5 tick
tick unfreeze
wait 100 fast                      # 以 sprint 尽快跑完 100 tick，结束后恢复原 sprint 状态
tick stop                          # 复位（恢复 20 TPS / 取消冻结与快进）

# 事件与包级断言
clearevents
waituntil event pickup count >= 1 timeout 60
assert event hurt count >= 1 contains demo_bot
demo_bot assert title Victory!
demo_bot assert sound ui.button.click
demo_bot assert packet ClientboundGameEventPacket count >= 1
capture evn event attack_entity count
capture ttl demo_bot title

# P1：GameTest 风格断言 / capture / 夹具 / 触发 / 快照 / 导航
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
demo_bot fixture save tpl1 4 200 4 5 200 5  # 区域模板（方块+方块实体 NBT）
demo_bot fixture paste tpl1 at 0 203 0
demo_bot fixture box 3 203 3 5 205 5          # barrier 空心壳（可加 blockId）
demo_bot fixture clearitems 32
demo_bot fixture playerstate save ps0
demo_bot fixture playerstate restore ps0
snapshot save snap1 0 203 0 1 203 1
demo_bot assert snapshot snap1 diff 1
snapshot clear snap1
demo_bot trigger randomtick 6 201 6 5        # 立即执行 5 次方块随机刻
demo_bot trigger tiletick 5 200 1 auto 0     # 调度方块计划刻（延迟 tick）
demo_bot trigger blockevent 4 200 2 auto 1 1 # 触发方块事件（箱子开合等）
demo_bot trigger update 4 200 2 light
demo_bot trigger removeentity @e[tag=trash]
demo_bot goto 5.5 200 5.5 tol 0.6 timeout 160
demo_bot follow @e[tag=pet,limit=1] 1.2 timeout 120
demo_bot collect minecraft:diamond 8 timeout 120
demo_bot lookat entity @e[tag=pet,limit=1] eyes
demo_bot raycast 4.5 201.5 2.5 4.5 198.5 2.5

# 条件等待：每 tick 轮询，复用断言条件，默认 600 tick 超时
demo_bot waituntil pos 10 64 10 1.0 timeout 200
waituntil block 10 63 5 minecraft:stone timeout 100
waituntil demo_bot alive timeout 100
log tick=${tick} rand=${rand:1:100}
```

语句一览：
- 全局：`spawn <name> [at x y z] [facing yaw [pitch]] [in <gamemode|dimension>]`、`despawn <name>`、`wait <ticks> [fast]`、`say <text>`、`log <text>`、`stop`、`server <command...>`、`require mod <modId>`、`tick <freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status>`、`clearevents`（或 `events clear`）、`trigger <randomtick|tiletick|blockevent|update|removeentity> ...`、`snapshot save <name> <x1 y1 z1> <x2 y2 z2> | snapshot clear <name> | snapshot list`、`assert block <x y z> <blockId>`、`assert var <name> <expected>`
  - `require mod <modId>`：模组未加载时脚本以 `SKIPPED` 结束（CI 视为跳过，不算失败）
  - `wait <ticks> fast`：开启 sprint 直到 N tick 跑完，随后恢复之前的 sprint 状态（脚本结束/停止时也会恢复）
  - `trigger` 与 `snapshot` 是全局语句；也可作为玩家动作 `bot trigger ...` 调用（作用于该假人所在维度）
- 流程控制与并发（解析期编译为跳转；`}` 与 `elif`/`else` 可写在同一行）
  - `if <条件> { ... } elif <条件> { ... } else { ... }`、`while <条件> { ... }`、`loop <count> [as <var>] { ... }`（运行时计数循环）
  - `break` / `continue`（仅限循环体内）；循环回跳超过 200000 次判为死循环并失败
  - `include <file>`：解析期把同目录脚本展开进来（最多 8 层嵌套、循环 include 报错）
  - `fork <label> { ... }` 启动并发分支（独立 runId/结果文件/pc 状态，继承父脚本变量的副本，**分支内修改的变量不回传**；共享世界与假玩家）；`join <label> [timeout <ticks>]` 等待分支结束（默认 600 tick）：分支 `COMPLETED` 且无失败才通过，否则主脚本失败；主脚本结束时未 join 的分支会被停止
  - 条件语法与 `waituntil` 相同（`var`/`block`/`blocknbt`/`entity`/`container`/`event` 或 `<player> <assert条件>`），支持前缀 `not` 取反
- 变量：`set <name> <value...>`、`calc <name> <expr...>`（+ - * / %、括号、一元正负）、`capture <var> <player> <field>`
  - capture 字段：`x/y/z/yaw/pitch/health/food/xp/selectedslot/vehicle/dimension/gamemode`、`slot:<itemId>`、`count:<itemId>`、`state:<snapshotKey>`、`pd:<persistentDataKey>`、`cap:<attachmentNameContains>.<field>`（匹配 registry key / 数据类 / 接口名；优先 getter，再反射字段）
    - P1 新增：`inv`（确定性紧凑 JSON，如 `{"selected":0,"slots":{"0":"minecraft:apple x5"}}`）、`effect:<effectId>`（剩余 tick）、`effectamp:<effectId>`（等级，无则 -1）、`attr:<attributeId>`（属性当前值）、`score:<objective>`、`adv:<advancementId>`（`1`/`0`）
    - 服务器级 capture：`capture <var> mspt`（最近 100 tick 平均 MSPT）、`capture <var> tps`（由 MSPT 估算）、`capture <var> raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]`（`blockId@x,y,z/face` 或 `miss`）
    - 客户端包语义：`title`、`subtitle`、`actionbar`、`screen`（注册表 id，如 `minecraft:generic_9x3`）、`lastsound`、`lastparticle`、`lastbossbar`、`bossbar`（当前 BOSS 条名字，逗号分隔）、`pkt:<PacketSimpleName>`（自 spawn 或 `packets clear` 起的收包计数）
  - capture 事件：`capture <var> event <type> count`（自上次 `clearevents` 起条数）、`capture <var> event <type> last [summary|tick|<data字段>]`
  - 替换：`${name}`（未定义会报错并中止）、`${tick}`（当前服务器 tick）、`${rand:min:max}`
- 世界/事件观测与断言（不再需要手动 `/data get`）：
  - `capture <var> e:<selector> health|alive|type|name|x|y|z|nbt <nbtPath>|effect:<effectId>|effectamp:<effectId>` — 支持原版选择器如 `@e[tag=boss,limit=1]`；`effect:` 返回剩余 tick（无效果为 0），`effectamp:` 返回等级（无效果为 -1）；`nbt <path>` 读取 `saveWithoutId` 后的实体 NBT
  - `capture <var> block <x> <y> <z> <nbtPath>` — 读取方块实体 NBT（含 `NeoForgeData`），路径用点号与 `[n]` 列表下标，如 `NeoForgeData.craftSuccess`、`Items[0].id`
  - `capture <var> container <x> <y> <z> <slot>` — 容器槽位物品 id（空槽为 `minecraft:air`）
  - `assert entity <selector> exists|notexists|count <op> <n>|health <op> <value>|effect <effectId> <op> <ticks>|holding <itemId|offhand:<itemId>>|inventory <itemId> [minCount]|nbt <nbtPath> [<op>] <value>|touching <x> <y> <z>` — 失败信息始终输出实际值；`inventory` 支持玩家背包与 `InventoryCarrier`（村民等）；`touching` 判断实体碰撞箱与方块碰撞箱相交
  - `assert blockstate <x> <y> <z> <prop=value> [prop=value ...]` — 逐属性校验方块状态（失败时列出可用属性/可选值）
  - `assert blocktag <x> <y> <z> <blockTagId>` — 校验方块是否属于方块标签（如 `minecraft:mineable/pickaxe`）
  - `assert redstone <x> <y> <z> [<direction>] <op> <power>` — 无方向时为最佳邻接信号，带方向时为该方向邻居对当前格发出的信号
  - `assert item <itemId|*> count <op> <n> [near <x> <y> <z> [radius]]` / `assert item <itemId|*> exists|notexists [near ...]` — 统计掉落物实体总物品数（默认全图，`near` 半径缺省 8）
  - `assert containerempty <x> <y> <z>` / `assert containercontains <x> <y> <z> <itemId> [count <op> <n>]`（缺省 `count >= 1`，跨槽位累计）
  - `assert snapshot <name> [same|diff <n>]` — 与 `snapshot save` 保存的状态比较（方块状态 + 方块实体 NBT 逐位置比较，列出 ≤8 条差异样例）
  - `assert mspt <op> <value>` — 最近 100 tick 平均 MSPT 断言
  - `assert blocknbt <x> <y> <z> <nbtPath> [<op>] <value>` — 两侧可解析为数字时按数值比较，否则支持 `= == != contains`
  - `assert container <x> <y> <z> <slot> <itemId|empty>`
  - `assert event <type> [count <op> <n>] [contains <text...>]` — 事件断言（默认 count >= 1；`contains` 须放在最后，对匹配事件的 summary 做子串匹配）；`waituntil event ...` 同样可用
  - 注：只依赖世界/服务器状态的断言（`item`/`container`/`containerempty`/`containercontains`/`blockstate`/`blocktag`/`redstone`/`snapshot`/`mspt`/`entity`/`event`/`blocknbt`/`var`）既可写成顶层 `assert ...`，也可以加前缀 `<bot> assert ...`（两者等价）
  - `assert render [player] <view> <baseline> <threshold>` — 离屏渲染单视图并与基线对比（见“视觉回归”）；无基线时自动记录
  - 事件类型（`EventLog`，自上次 `clearevents` 起计数，最近 1024 条保存在环形缓冲）：`join`、`leave`、`respawn`、`dimension`、`hurt`、`death`、`block_break`、`block_place`、`use_block`、`use_item`、`interact_entity`、`interact_entity_at`、`attack_entity`、`pickup`、`container_open`、`container_close`、`chat`、`advancement`、`trade`、`sleep`
- 时间控制（见上）与测试状态控制（玩家动作，不再手动 `/data` 或等冷却）：
  - `useair [times]` — 直接发送 `ServerboundUseItemPacket`，不做方块/实体射线，保证在空气中右键
  - `sneak <on|off|toggle>` — 通过真实 `PRESS/RELEASE_SHIFT_KEY` 数据包显式控制潜行
  - `pdset <key> <value>` / `pdget <key>` — 玩家持久化 NBT；值自动识别 bool/int/long/double/string
  - `blockdata merge <x> <y> <z> <snbt>` — 等价于 `/data merge block`
  - `containerset <x> <y> <z> <slot> <item> [count] [snbt]`（也支持 `<x,y,z>` 单 token）— 写入/清空容器槽位（`empty`/`air` 清空）
  - `cooldown clear [itemId|all]` — 清物品冷却，便于连续测 skill1/skill2
  - `fixture platform <radius>` — 在假人脚下生成石头平台（并清空平台上方 3 格）
  - `fixture arena [radius]` — 清天气/时间、难度 NORMAL、关闭 `doMobSpawning/doDaylightCycle/doWeatherCycle`，并生成隔离平台（默认半径 8）
  - `fixture player` — 重置背包/效果/冷却/持久化数据/生命并回到出生点
  - `fixture save <name> <x1 y1 z1> <x2 y2 z2>` / `fixture paste <name> [at <x y z>]` — 保存/粘贴区域模板（方块状态 + 方块实体 NBT；`min` 角落对齐；缺省回原位置；上限 262144 格；仅内存，重启清空）
  - `fixture box <x1 y1 z1> <x2 y2 z2> [blockId]` — 生成长方体空心壳（默认 `minecraft:barrier`）
  - `fixture clearitems [radius]` — 清除假人周围掉落物实体（默认 16，范围 1-128）
  - `fixture playerstate save|restore <name>` — 保存/恢复假人完整玩家 NBT（位置/朝向/背包/效果/生命/经验/模式等；恢复时显式应用 `playerGameType` 并重发选中槽位/菜单同步）
  - `cleanup entities tag:<tag> | type:<entityId> | @e[...]` — 移除匹配实体（跳过玩家）
  - `cleanup blocks <x1> <y1> <z1> <x2> <y2> <z2>` — 区域填充空气（上限 32768 格）
  - `random seed <long>` / `random next <double>` — 测试专用随机控制：按字段类型反射改写 `ServerLevel.random` 的 LCG 状态（兼容生产映射，无需 Mixin）。`random next 0.9` 使下一次 `nextDouble()` ≈0.9，20% 成功率的配方必失败；`random next 0.01` 必成功
  - `net delay <ticks> [jitter]` / `net reorder <on|off>` / `net clear` / `net status` — 模拟客户端包延迟、抖动与同一 tick 内乱序（Clientbound）；`net clear` 立即投递积压包
  - `disconnect` / `reconnect` — 断开假玩家连接；或断开后用同一 UUID/位置/游戏模式重新登录，验证 playerdata、容器与附件重连同步
- 条件等待：`waituntil <player> <条件...> [timeout <ticks>]`、`waituntil block|blocknbt|entity|container|var|event <条件...> [timeout <ticks>]`；也可写成玩家作用域 `<player> waituntil <条件...>`
- 变量断言：`assert var <name> <expected>`（字符串/数值相等）或 `assert var <name> <op> <value>`（`> >= < <= = == != <>`）；`assert var <name> contains <text...>`（子串匹配，多词自动以空格拼接）
- 玩家（`<name> <action ...>`）：与命令动作一致，额外支持：
  - ActionPack：`key <key> once|continuous|interval <ticks>`、`stop`（停止全部持续动作/按键/挖掘/使用；若在导航中则同时取消导航）、`drop [mainhand|offhand|slot:<0-40>] [all]`、`jump`、`wakeup`、`packets clear|status`
  - P1 导航与射线：`goto <x y z> [tol <d>] [timeout <ticks>]`、`follow <selector> [distance] [timeout <ticks>]`、`collect <itemId|nearest|any|*> [radius] [timeout <ticks>]`、`lookat entity <selector> [eyes|feet|closest]`、`trigger <...>`、`raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]`
  - 玩家断言：`assert alive|dead|held <item>|inv <item> [count]|slot <i> <item>|menuslot <i> <item>|cursor <empty|itemId>|menu <name>|health <op> <value>|pos <x> <y> <z> [tol]|block <x y z> <id>|cap <name>|riding [type]|notriding|chat <text...>|effect <effectId> [amp <op> <n>] [duration <op> <n>]|attribute <attributeId> <op> <value>|score <objective> <op> <value>|advancement <advancementId>`
  - 客户端包断言：`assert title|subtitle|actionbar <text...>`、`assert screen <idContains>`、`assert sound <idContains> [count <op> <n>]`、`assert particle <idContains> [count <op> <n>]`、`assert bossbar <nameContains>`、`assert packet <PacketSimpleName> [count <op> <n>]`
- 拖拽动作：`drag <slots> [left|right|middle]`（左/右键拖拽每槽 1 个，中键每槽整组；需先把物品拿到光标）
- 渲染动作（需 runClient 在线，异步等待结果）：`render [target] [views|obj] [size] [front,left,...]`
  例：`bot1 render`、`bot1 render obj`、`bot1 render 384 front,top`、`bot1 render other_bot views 512`
- 失败策略：默认遇到失败立即停止（`/efp script run <file>`）；`/efp script run <file> continue` 继续执行。

示例：`examples/features/`（P0：`tick_control.exfp`、`action_pack.exfp`、`control_flow.exfp` + `flow_helper.exfp`、`events_packets.exfp`；P1：`p1_asserts.exfp`、`p1_fixtures.exfp`、`p1_navigation.exfp`，配套 `_test/run_feature_pack.sh`）、`examples/yvanchuxiuzhen121/fabao_upgrade.exfp` + `fabao_skills.exfp`（P1-6 回归套件）、`examples/yvanchuxiuzhen121/fabao_skill_p02.exfp`（useair / sneak / cooldown clear / pdset 连续技能测试）、`examples/yvanchuxiuzhen121/lianqi_assert.exfp`（方块 NBT / 容器槽位断言 + blockdata/containerset）、`examples/yvanchuxiuzhen121/fixture_smoke.exfp`（fixture/cleanup，连续运行两次结果一致）、`examples/yvanchuxiuzhen121/plugin_demo.exfp` + `examples/plugin-demo/`（测试扩展 SPI 示例插件 mod）、`examples/wudao/`（武道模组联调示例）、`examples/ci/`（CI 套件的通过/失败/跳过示例）、`examples/visual/`（视觉基线对比示例）、`examples/network/net_fault.exfp`（包延迟/乱序 + 重连同步）。

---

## 结构化结果与 CI

每次运行在日志旁输出机器可读结果：

- `results/<runId>.json` — 运行状态、成功/失败数、耗时、文件路径，以及 `cases[]`：
  每个用例含 `line`、`type`、`name`、`status`（`OK`/`FAILED`/`CANCELLED`/`SKIPPED`）、`message`、
  `startTick`/`endTick`/`durationTicks`；断言另有 `actual`/`expected`/`op`（同时放在 `data` 内）。
  失败用例示例：

  ```json
  {"line": 5, "name": "assert var expected 11", "status": "FAILED",
   "message": "var expected is '10' instead of '11'",
   "actual": "10", "expected": "11", "op": "="}
  ```
- `results/<runId>.xml` — JUnit XML（`<testsuite>`，每个用例一个 `<testcase>`；
  失败为 `<failure>`，取消为 `<skipped>`）。

机器可读启动回执（单行 JSON，含 `runId`、`json`、`xml`、`log` 与初始状态）：

```text
efp script run <file> --json [continue]
```

顺序执行 CI 套件（上一个脚本结束后才启动下一个；任一失败返回非 0）：

```bash
node _test/run_suite.cjs pass_demo.exfp fabao_skill_p02.exfp
# 环境变量：RCON_HOST / RCON_PORT / RCON_PASS / EFP_SUITE_TIMEOUT（毫秒）
# 逐个输出 PASS/FAIL/SKIP，失败时给出脚本行号与 actual/expected；
# 汇总写入 results/suite_<ts>.json，任一失败/超时退出码为 1
```

说明：`--json` 与 `continue` 可组合（`--json continue` 失败后继续）。套件刻意串行——
脚本按固定名字 spawn/despawn 假人，并发运行会互相干扰。带 `require mod <id>` 的脚本在缺少模组时
输出 `SKIP`，不会让套件失败。

### 内置回归套件

`_test/run_regression.sh` 会把最新脚本复制到 dev 服务器并跑完整套件：

```bash
_test/run_regression.sh
# 默认服务器目录 run，可用 EFP_SERVER_DIR 覆盖
```

当前套件（均已在 yvanchuxiuzhen 1.21.1 dev 服务器实测，6 个脚本共 349 条断言全过）：

- `fabao_upgrade.exfp` — 9 级鼎 + `lianqi=100`（100% 成功率），星陨·极（resultType 35）与
  血煞·极（34）晋级，“鼎炉等级不足”失败分支，以及 `random next` 强制失败/成功分支。**85/85**
- `fabao_skills.exfp` — 11 件主动法宝：skill1 对范围内目标掉血、每件法宝单独断言远处目标未受伤，
  skill2 抽测（霜月·极抗性 / 风晶短刃跳跃）。目标戴头盔，避免日晒燃烧干扰血量。**121/121**
- `fabao_skill_p02.exfp` — 连续施法、冷却门控与清除、`pdset/pdget`、效果时长/等级断言。**55/55**
- `fabao_liandan.exfp` — 本命法宝认主（反射调用 `bindWithBlood`）、attachment 境界 capture、
  精血自定义名组件、炼丹。**34/34**
- `lianqi_assert.exfp`（30/30）、`fixture_smoke.exfp`（24/24）、`examples/smoke121.exfp`（16/16）、
  `examples/network/net_fault.exfp`（23/23）。

视觉回归实测：`vis_pass` 基线记录/对比通过，`vis_fail_demo` 金甲差异 33.1% 正确失败，
恢复后再次通过（e1=0 e2=0 e3=1 e4=0）。

宗门场景（`sect_defense`、`recruit`）暂未纳入套件：当前 dev 运行环境没有 `yvanchuzongmen`
（以及 `diguoshidai`、`yvanchuxiuzhenfulu`、`yvanchujiguan`），且招募流程需要客户端自定义包往返。
需要先接入这套运行环境（并加一个宗门侧 SPI 动作），再补这两个脚本。

### 故障注入与确定性随机

- `random seed <long>` 设置假玩家所在 `ServerLevel.random` 的原版 LCG 状态；`random next <double>`
  搜索一个使下一次 `nextDouble()` 落在目标 ±1e-4 内的状态并报告预测值。实现按字段类型（AtomicLong）
  反射，生产 SRG 同样可用，不需要 Mixin；非原版随机源会明确报错。
  `examples/yvanchuxiuzhen/fabao_upgrade.exfp` 用它让 20% 成功率的炼器必失败（产出火药），再必成功。
- `net delay/reorder` 把 Clientbound 包积压在模拟客户端中延迟投递（同一 tick 内可选倒序），
  传送确认也会一起延迟。`examples/network/net_fault.exfp` 在延迟+抖动+乱序下完成传送、开箱并断言
  菜单/容器状态，然后重连验证同步。
- `reconnect` 移除玩家后立即用同一离线 UUID、位置与游戏模式重新登录；playerdata（背包）与世界容器
  保持，示例中有断言。注意：箱子上方有实心方块会导致原版无法打开，夹具需清空上方空间。

示例脚本已放在 `examples/demo.exfp`、`examples/gui_advanced.exfp`（GUI 拖拽/光标丢弃/interactAt）、`examples/wait_until_demo/*.exfp` 与 `run/exfakeplayer/scripts/`，服务器内执行 `/efp script run demo.exfp` 即可。

### 示例：给修仙模组写测试（真实落地）

`examples/yvanchuxiuzhen/` 提供了对 `yvanchuxiuzhen`（修真模组）的落地脚本与联调说明：

- `examples/yvanchuxiuzhen121/fabao_upgrade.exfp`：9 级鼎 + 星陨·极 / 血煞·极晋级 + 失败分支 + 随机确定性分支，**85/85**
- `examples/yvanchuxiuzhen121/fabao_skills.exfp`：11 件法宝技能伤害/范围，**121/121**
- `examples/yvanchuxiuzhen121/fabao_skill_p02.exfp`：连续施法/冷却/效果断言，**55/55**
- `examples/yvanchuxiuzhen121/fabao_liandan.exfp`：attachment 境界读取 + 本命法宝认主 + 炼丹，**34/34**
- 迁移说明（`ForgeData`→`NeoForgeData`、1.21 实体属性 NBT、物品组件自定义名）见
  [examples/yvanchuxiuzhen121/README.md](examples/yvanchuxiuzhen121/README.md)

关键能力：`capture jj bot cap:IYvanchuxiuzhenData.jingjie` 遍历 NeoForge attachment registry（匹配
registry key / 数据类 / 接口名，getter 优先）、`assert var` 数值比较、`assert blocknbt ... NeoForgeData.*`。

同目录下还有 `fabao_liandan.exfp`（法宝 + 炼丹子模组联调：本命法宝认主、状态查询、炼丹炉 GUI 打开与放料断言），实测 25/25 通过；子模组通过 `flatDir + fg.deobf` 依赖加载，详见同一 README。

---

## 视觉回归

`assert render [player] <view> <baseline> <threshold>` 由已连接的 `runClient` 离屏渲染单个视图并与基线 PNG 比较：

- 基线目录（客户端 game dir）：`exfakeplayer/baselines/<baseline>/<view>.png`；基线不存在时自动记录
  （本次 case 以 `baselineCreated` 通过）。
- `threshold` 为允许的差异像素占比（0.0–1.0）。比较会忽略两侧全透明像素，并按通道容差 8 判定，
  因此 GPU 舍入 / 抗锯齿抖动不算差异（常用通过阈值 `0.005`–`0.02`）。
- 不一致时 case 失败，并在 `exfakeplayer/renders/<player>_<timestamp>_compare/` 写出
  `actual.png` 与 `diff.png`（差异像素标红）。JSON case 含 `actual`（差异比例）、`expected`
  （阈值）、`actualPath`、`diffPath`、`baselinePath`。
- 假玩家改用**稳定离线 UUID**（`OfflinePlayer:<name>`），客户端默认皮肤与 playerdata 在
  despawn/spawn 之间保持稳定。注意 playerdata 会持久化：需要“无装备”状态时显式清空装备
  （或用 `fixture player`）。
- 记录基线前先渲染一次（如 `bot render views 512 front`）让客户端皮肤/纹理加载完成；
  `examples/visual/vis_pass.exfp` 展示了这一预热步骤。
- 需要客户端在线：以 `EFP_CLIENT_AUTOJOIN=1` 启动 `runClient`。

`_test/run_visual_flow.sh` 会一次性跑完整闭环（启动服务器与自动加入的客户端 → 记录基线 → 连续两次通过
→ 整套金甲失败示例 → 恢复装备后再次通过）。实测结果 `e1=0 e2=0 e3=1 e4=0`，失败示例产出约 31% 的
diff 图（金甲区域标红）。

示例：`examples/visual/vis_pass.exfp`、`examples/visual/vis_fail_demo.exfp`。

---

## dump 输出

`/efp dump <name> full` 在 `<serverDir>/exfakeplayer/dumps/` 生成：

- `*_full.json`：identity（位置/血量/饥饿/经验/模式/属性/效果/背包）、`nbt`（`saveWithoutId` 全量 NBT）、`state`、`menu`（全部槽位快照）、`attachments`、`memory`、`history`（最近动作）、`client`（模拟客户端收到的包/聊天/界面记录）
- `*_full.snbt`：SNBT 文本
- `dump cap`：枚举 NeoForge attachment registry 中的全部类型，逐个查询玩家是否存在附加数据并序列化（深度 6，支持循环引用保护），输出 `present`/`missing`
- `dump mem`：Runtime 内存、Heap/NonHeap、内存池、GC、线程/类加载、uptime，以及玩家对象的字段树（深度 2）与对象身份哈希

---

## 实现原理（重要）

1. **真实玩家加入**：`new ServerPlayer` + 真实 `Connection` + `PlayerList#placeNewPlayer`，随后 `PlayerLoggedInEvent` 等原版/NeoForge 流程全部触发。
2. **模拟客户端**：向 `Connection` 注入 `EmbeddedChannel`（AT/反射），捕获所有 Clientbound 包；自动回复 `ServerboundAcceptTeleportationPacket`（传送确认），记录聊天/界面/选中槽位。连接同时被标记为已完整协商的 NeoForge mock 连接（`NetworkRegistry.configureMockConnection`），模组可在登录阶段向假玩家发送自定义 payload。连接不 tick（不发送 keepalive / 不会因 floating 被踢）。
3. **动作注入**：按键/交互全部构造真实的 `Serverbound*Packet` 并调用 `ServerGamePacketListenerImpl` 的公开 handler（与网络层解析后的路径完全一致）。
4. **服务端物理**：`ServerPlayer#doTick`（原版由网络连接的 tick 驱动）由框架每 tick 驱动；移动输入写入 `xxa/zza/jumping`，再把物理结果以 `ServerboundMovePlayerPacket.PosRot` 回报（经过 `handleMovePlayer` 的校验、落地与坠落伤害路径）。
5. **破坏流程**：与真实客户端一致——START 包开启进度，本地按 `getDestroyProgress` 累积，进度满发 STOP 包，由服务端 `handleBlockBreakAction` 完成破坏与掉落。
6. **GUI**：`ServerboundContainerClickPacket` 携带真实 stateId 与 carried 物品；`openmenu crafting` 会在玩家旁临时放置工作台方块（`CraftingMenu.stillValid` 需要），菜单关闭自动恢复空气。
7. **载具**：上船/矿车走真实交互包；船在服务端不运行客户端物理（`Boat#isControlledByLocalInstance` 为 false），位置由载具移动包权威驱动——框架按真实客户端的控制模型模拟划船（W/S 加减速、A/D 转向、被碰撞阻挡时减速），并把 `ServerGamePacketListenerImpl` 的 `lastVehicle/vehicleGood` 跟踪字段手动维护（无真实连接 tick）；矿车等由服务端物理驱动的载具只做位置同步。下马走潜行按键 → `wantsToStopRiding` → `Player#rideTick` 的真实路径。
8. **创造物品栏**：`ServerboundSetCreativeModeSlotPacket` 走真实 handler（仅创造模式生效），支持槽位 1-45、数量与完整 SNBT；`creativegive` 自动合并空槽/快捷栏。
9. **远程渲染闭环**：自定义 `SimpleChannel`（`exfakeplayer:main`）。服务端脚本/命令发出 `RenderRequestPacket`（requestId/目标名/类型/尺寸/视图），客户端在渲染阶段执行离屏渲染后用 `RenderResultPacket` 回传文件列表；服务端 `RenderRequests` 维护请求表、超时（20 秒）并把结果回给命令者或脚本回调。没有真实客户端时请求立即失败。

10. **tick 时间控制（Mixin）**：`MinecraftServerTickMixin` 只注入两处——`tickChildren` HEAD（冻结且无步进预算时 `ci.cancel()`，世界/实体/方块实体停止 tick，但 `ServerTickEvent`、脚本与命令仍按服务器循环推进；`ServerTickEvent.Pre` 调 `TickControl.beginTick()` 记录本 tick 是否驱动假玩家，冻结时跳过 `FakePlayerManager.tickPre/tickPost`）与 `waitUntilNextTick` HEAD（1.21.1 原版调度字段为纳秒 `nextTickTimeNanos / delayedTasksMaxNextTickTimeNanos`：快进时把 `delayedTasksMaxNextTickTimeNanos` 设为 `Long.MAX_VALUE` 并把 `nextTickTimeNanos` 拉回当前纳秒；自定义速率时按 `1000/rate` 毫秒推进自建 deadline 并改写两个字段；退出快进/恢复 20 TPS 时对齐一次调度）。Mixin 由 NeoForge 内置 Mixin 提供，配置为资源根目录的 `exfakeplayer.mixins.json`（`compatibilityLevel: JAVA_21`，无需 refmap——1.21.1 NeoForge 运行在官方 Mojmap 名称上），并在 `neoforge.mods.toml` 通过 `[[mixins]] config = "exfakeplayer.mixins.json"` 注册。
11. **服务端事件日志**：`ServerEventLogger` 通过 `@EventBusSubscriber(modid = "exfakeplayer")` 自动注册到 NeoForge 游戏总线，监听 `PlayerLoggedInEvent/PlayerLoggedOutEvent/PlayerRespawnEvent/PlayerChangedDimensionEvent/LivingDamageEvent.Post/LivingDeathEvent/BlockEvent.BreakEvent/BlockEvent.EntityPlaceEvent/PlayerInteractEvent.*/AttackEntityEvent/ItemEntityPickupEvent.Post/PlayerContainerEvent.*/ServerChatEvent/AdvancementEvent.AdvancementEarnEvent/TradeWithVillagerEvent/CanPlayerSleepEvent`，写入 `EventLog`（每服务器一个，环形 1024 条 + 类型计数，`clearevents` 清空）。`hurt` 取 `LivingDamageEvent.Post#getNewDamage()` 且忽略 0 伤害；`pickup` 取 `ItemEntityPickupEvent.Post#getOriginalStack()`（拾取前的原始堆叠）；`advancement` 使用 `AdvancementHolder#id()`；`sleep` 在 `CanPlayerSleepEvent#getProblem() == null` 时记录。`PlayerActions.chat` 在广播前手动发布 NeoForge `ServerChatEvent`（可被监听/取消/改写），模拟客户端捕获 `ClientboundPlayerChatPacket`/`ClientboundDisguisedChatPacket` 到聊天日志。
12. **模拟客户端包语义记录**：`SimulatedClient` 拆开 `ClientboundBundlePacket` 逐包计数，并额外解析 `ClientboundSetTitleTextPacket`/`SetSubtitleTextPacket`/`SetActionBarTextPacket`（record 访问器 `text()`）/`ClearTitlesPacket`/`ClientboundSoundPacket`（`getSound()` Holder → 注册表 id）/`ClientboundLevelParticlesPacket`/`ClientboundBossEventPacket`（`dispatch(Handler)`）/`ClientboundOpenScreenPacket`（`BuiltInRegistries.MENU` 注册表 id，如 `minecraft:generic_9x3`）/`ClientboundGameEventPacket` 写入 `packetNotes`（最近 256 条）与 `latestTitle/...` 缓存；`packets clear` 清空计数与语义缓存。
13. **脚本控制流**：`ScriptParser` 改为「行 → AST → 带跳转地址的扁平指令」：`if/elif/else`、`while`、运行时 `loop`、`break/continue` 编译为 `JUMP`/`JUMP_IF_FALSE`（条件 token 存于 `ScriptOp.cond`，运行时复用 `waituntil` 求值并支持 `not`；回跳超过 200000 次判死循环）；`include` 在解析期展开（最多 8 层、循环包含报错）；`fork <label>` 在 `ScriptManager.startFork` 中创建独立 `ScriptRunner`（自己的 runId/结果文件/变量副本，共享 `branches` 表支持嵌套 fork），`join` 轮询分支状态并传播失败，主脚本 `finish` 时停止仍未结束的分支。`}` 与 `elif`/`else` 同行写法在词法阶段拆行。
14. **ActionPack**：`KeySimulator` 新增 `once`（use=准星右键 `useRaycast`、attack=准星攻击 `attackRaycast`）、`continuous`（= `down`：攻击每 5 tick 一次、使用保持长按）、`interval <ticks>`（调度器周期执行，首次立即执行）与 `stopAll`（松开按键、取消 hold/press/interval/连击任务、`abortActiveMine`、`endUse`）；`PlayerActions.drop(target, all)` 对 `mainhand` 走真实数据包（Q/Ctrl+Q），对 `offhand`/`slot:N` 直接修改背包并调用 `Player#drop`（仍触发 `PlayerDropItemEvent`/NeoForge 对应事件）；`SpawnOptions` 解析 `at/facing/in`（游戏模式或维度）并兼容旧位置参数与 `~` 相对坐标。
15. **P1 断言/观测库**：`ScriptRunner` 新增 `TRIGGER`/`SNAPSHOT` 指令与一组服务端/玩家断言：方块状态按 `Property#getValue` 校验并输出可选值；方块标签用 `TagKey.create(Registries.BLOCK, ...)` + `BlockState#is`；红石信号 `getBestNeighborSignal` / `getSignal(pos.relative(dir), dir)`；掉落物按 `ItemEntity` 统计；容器走 `Container`；实体断言用 `EntitySelectorParser(reader, true)` + `CommandSourceStack`（假玩家源临时 `withPermission(2)`，否则 `@e` 报权限错误）与 `saveWithoutId` NBT 路径；`touching` 用方块碰撞形状 `bounds().move(pos)` 与实体 `AABB` 相交；玩家效果/属性/计分板/进度适配 1.21.1 API：`Holder<MobEffect>`（`BuiltInRegistries.MOB_EFFECT.wrapAsHolder`）+ `MobEffectInstance`、`Holder<Attribute>`（`BuiltInRegistries.ATTRIBUTE.getHolder`）+ `AttributeInstance#getValue`、`Scoreboard#getOrCreatePlayerScore(ScoreHolder.forNameOnly(name), objective).get()`、`ServerAdvancementManager#get(ResourceLocation)` → `AdvancementHolder` + `PlayerAdvancements#getOrStartProgress(holder).isDone()`。只依赖世界的断言在 `<bot> assert ...` 时自动转交服务端实现（`isServerOnlyAssert`）。capture 新增 `inv`（按容器下标升序拼确定性 JSON）、`effect:`/`effectamp:`/`attr:`/`score:`/`adv:`、`raycast`（`Level#clip(ClipContext)`，统一使用 `CollisionContext.empty()`，支持 collider/outline/visual 与流体模式）、`mspt`/`tps`（`MinecraftServer#getTickTimesNanos()` 非 0 样本平均）与 `e:<sel> nbt <path>`。
16. **夹具、确定性触发与快照**：`RegionTemplates` 以 `BlockState[]` + `BlockEntity#saveWithFullMetadata(level.registryAccess())` 保存模板，粘贴时 `level.setBlock(pos, state, Block.UPDATE_CLIENTS)` 后再 `BlockEntity#loadWithComponents(tag, level.registryAccess())`（重写 x/y/z）还原容器内容；`SnapshotStore` 同结构逐位置比较状态与方块实体 NBT（`Objects.equals`）并列出差异样例；`FixtureActions` 新增 `box`（`setBlockAndUpdate` 包壳）、`clearitems`、`playerstate`（`ServerPlayer#saveWithoutId` / `Entity#load` + 显式 `GameType.byId(tag.getInt("playerGameType"))` 与 `setGameMode`、重发 `ClientboundSetCarriedItemPacket`、菜单 `broadcastChanges`）；`WorldTriggers` 直接调用 `BlockState#randomTick`（每次循环重读当前状态）、`Level#scheduleTick`、`Level#blockEvent`（下一 tick 由 `ServerLevel` 处理，`triggerEvent` 返回 true 时广播 `ClientboundBlockEventPacket`）、`updateNeighborsAt`/`updateNeighbourForOutputSignal`/`LightEngine#checkBlock`、`Entity#discard`（跳过玩家）。模板/快照/玩家状态按服务器存于 `IdentityHashMap`，`ServerStoppedEvent` 清理。
17. **服务端寻路导航**：`Navigation` 在脚下方块格上做 4 方向 A*（可站立 = 脚+头两格可通行且非流体/火/仙人掌/细雪 + 下方完整碰撞方块 `maxY ≥ 1` 且非岩浆块/营火等伤害方块；平地代价 1、跳上 1 格代价 2、下落 1-3 格代价 1+0.5×落差；上限 8000 次扩展与 ±6 高度窗口）；每 tick 在 `keys.tickPre()` 之后、`ServerPlayer#doTick()` 之前由 `tickNavigation` 写入 `zza=1` 与目标朝向 `yaw/yHeadRot/yBodyRot`，目标高于脚部或平地卡住 20 tick 时 `setJumping(true)`（服务端 `LivingEntity#aiStep` 在 `jumping && onGround` 时调用 `jumpFromGround`），路径点到达判定为水平 0.35 半径内且 |dy|≤0.85；卡住 80 tick / 超时 / 无路径则失败；`follow` 每 10 tick 重新规划，`collect` 在 1.15 格内原地等待拾取（40 tick 超时），`stop` 取消导航并回调 CANCELLED，玩家移除/停服静默取消。
---

## 已知限制

- 渲染导出必须在 `runClient` 中执行；服务器无头环境只能做三视图之外的 dump。
- 离线服务器下假玩家皮肤为默认皮肤（Mojang 皮肤服务按 UUID/名字解析，离线 profile 无纹理属性）。
- `chat` 使用服务端聊天广播路径，不触发 1.21.1 的安全聊天签名校验（开发服务器 `enforce-secure-profile` 默认关闭）。
- `/efp cmd` 使用假玩家自己的权限执行命令；需要 OP 时先 `/efp run <name> op true`（会写入服务器 ops.json）。
- `openmenu crafting` 会临时放置一个工作台方块并在关闭后移除；`openblock <pos>` 则完全真实（右键已有方块）。
- 船驾驶为简化的客户端物理（服务端载具移动包权威、碰撞/落地由服务端校验）：不做水面浮力/上下浮动、不做复杂船体倾覆；矿车等由服务端物理驱动的载具只同步位置。
- 创造槽位（`creative set`）使用 InventoryMenu 编号；脚本断言 `assert slot <i>` 使用玩家背包容器下标（hotbar 0-8、背包 9-35、盔甲 36-39、副手 40）。
- 导航寻路假设整格碰撞地形：水/岩浆/火/仙人掌/细雪/岩浆块/营火等视为不可通行，不识别台阶/楼梯/门/栅栏门/梯子/船等非整格通行方式（卡住 80 tick 后失败）；同一假人同时只能有一个导航任务（再次 `goto/follow/collect` 需先 `stop` 或等待结束）；导航期间每 tick 覆盖 `zza/yaw/jumping`，会与本脚本或 fork 分支的 `key` 移动输入冲突；`collect` 对仍有 pickup delay 的掉落物等待 40 tick 后失败。
- `fixture save/paste` 模板、`snapshot` 快照与 `fixture playerstate` 状态仅存在内存（按服务器实例隔离，重启清空），单次区域上限 262144 格（64³）；快照比较使用方块实体完整 NBT（`saveWithFullMetadata`），仍在变化的容器/漏斗等会体现为差异。
- `fixture playerstate restore` 通过 `Entity#load` 恢复玩家 NBT 并显式补上游戏模式（原版只在 `PlayerList` 登录流程中读取 `playerGameType`）；不恢复客户端侧正在打开的菜单，也不会重置能力/冷却缓存。
- `trigger randomtick` 直接调用一次 `BlockState#randomTick`（不读取 `randomTickSpeed` 规则）；`trigger blockevent` 需在下一 tick 方块事件被 `ServerLevel` 处理且该格仍是原方块；`trigger tiletick` 只调度方块计划刻；`trigger removeentity` 直接 `discard`，不触发死亡/掉落流程。
- 假玩家默认权限等级 0：需要 `@e` 选择器的解析（`follow` / `lookat entity` / `cleanup entities @e[...]`）会临时 `withPermission(2)` 再调用 `findEntities`，不会修改假人的真实 OP 状态。
- tick 时间控制依赖 `exfakeplayer.mixins.json`（已在 `neoforge.mods.toml` 的 `[[mixins]]` 注册）以及 `MinecraftServer` 的 `nextTickTimeNanos / delayedTasksMaxNextTickTimeNanos` 字段；若未来 NeoForge/Minecraft 版本修改这两个字段名或调度方式，需要同步调整 `MinecraftServerTickMixin`。
- 1.21.1 脚本物品 NBT 使用 1.20.5+ 组件格式：`{Item:{id:"minecraft:diamond",count:3},PickupDelay:32767s}`（`count` 为 int，不再有 `Count:3b`/`tag`）；`/item replace ...` 建议改用框架动作 `containerset <x y z> <slot> <item> [count]`。
- 客户端渲染自动化参数 `EFP_CLIENT_TEST_PLAYER` 会以 `--quickPlayMultiplayer 127.0.0.1:25565` 自动连服，仅在测试时设置。

---

## 目录结构

```
1.21.1exfakeplayer/
├─ build.gradle / gradle.properties / settings.gradle   ModDevGradle 2.0.144 + NeoForge 21.1.249（JDK 21）
├─ src/main/java/com/lisheng/exfakeplayer/
│  ├─ ExFakePlayerMod.java          主类（命令/tick/生命周期/事件/插件）
│  ├─ api/                          公共 API（spawn/get/execute/ActionResult/事件）
│  │  └─ test/                      测试扩展 SPI（ExFakePlayerTestPlugin/TestExtensions/TestContext/事件）
│  ├─ command/ExFakePlayerCommand   /efp 命令树（含 tick/events/trigger/snapshot/stop/spawn options）
│  ├─ mixin/MinecraftServerTickMixin  tick 控制混入（tickChildren 取消 + waitUntilNextTick 纳秒调度改写）
│  ├─ server/
│  │  ├─ FakePlayerManager          注册表与 spawn/remove
│  │  ├─ FakePlayerController       玩家门面（tick/调度/历史）
│  │  ├─ SimulatedClient            模拟客户端（Clientbound 捕获/传送 ack/包语义记录/包计数）
│  │  ├─ ServerDiagnostics          diag/recipecheck
│  │  ├─ tick/TickControl           tick 状态机与统一入口（freeze/step/rate/sprint/stop/status）
│  │  ├─ event/EventLog + ServerEventLogger   NeoForge 事件日志与 @EventBusSubscriber 监听
│  │  ├─ action/                    按键(ActionPack)/动作/挖掘/GUI/夹具(模板·box·playerstate)/调度器/分发表/SpawnOptions/WorldTriggers/Navigation
│  │  ├─ dump/                      NBT/反射/attachment/内存 dump
│  │  ├─ integration/               可选模组集成（FabaoIntegration/FabaoTestPlugin）
│  │  ├─ plugin/                    测试插件注册表（ServiceLoader + NeoForge 事件）
│  │  └─ script/                    DSL 解析（AST/跳转/include/fork）/执行/管理/SnapshotStore 区域快照
│  └─ client/                       客户端命令、离屏五视图、OBJ 导出
├─ src/main/resources/
│  ├─ exfakeplayer.mixins.json      Mixin 配置（在 neoforge.mods.toml 的 [[mixins]] 注册）
│  └─ META-INF/...                  neoforge.mods.toml（version 1.21.1-0.3.0）+ accesstransformer.cfg
├─ examples/                        示例脚本（features/ 为 P0+P1 回归）+ 修仙联调 + 武道示例 + plugin-demo 示例插件 mod
└─ _test/                           RCON 测试脚本（rcon.cjs / run_suite.cjs / run_selftest.sh / run_feature_pack.sh）
```
