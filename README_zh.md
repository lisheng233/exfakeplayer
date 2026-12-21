[English](README.md) | **简体中文**

# Ex Fake Player

**面向 Minecraft 1.12.2 / Forge（14.23.5.2860）开发环境的真实假玩家测试框架。**

包名：`com.lisheng.exfakeplayer` · Mod ID：`exfakeplayer` · 版本：`1.12.2-0.3.0`

每个虚拟玩家都是一个**真实的 `EntityPlayerMP`**：通过 `PlayerList#initializeConnectionToPlayer` 完成登录，配合真实的 `NetHandlerPlayServer` 与自定义 `SimulatedNetworkManager`（继承 `NetworkManager`），进入服务端玩家列表、触发登录/登出流程、拥有 playerdata 持久化，对其它模组而言与真人玩家无异。所有操作都经由真实的数据包处理链（`NetHandlerPlayServer#process*`）执行。

---

## 功能总览

| 需求 | 实现 |
| --- | --- |
| 真实 player（一个或多个） | 真实 `EntityPlayerMP` + `NetHandlerPlayServer` + `SimulatedNetworkManager`；`/efp spawn` 可生成任意数量 |
| 模拟人类按键（时长/次数/间隔） | `key tap/press/hold/down/up`；移动键写入 `moveForward/moveStrafing` 并驱动服务端物理，动作键注入对应的真实数据包 |
| 模拟 GUI 操作（原版） | `CPacketClickWindow` → `Container#slotClick`，支持 left/right/shift/double/drop/dropall/middle 与 `find:<item>`、`-999`（界面外点击）、拖拽（QUICK_CRAFT）；另有菜单按钮/铁砧重命名/成书/告示牌/信标/交易 |
| 创造模式物品栏 | `CPacketCreativeInventoryAction`：`creativegive` / `creativeset`（槽位 1-45，支持 SNBT） |
| 载具交互 | `ride`（实体交互上车/上船）、`dismount`（潜行下马）、`vehiclemove`（`CPacketVehicleMove`）、`paddle`（`CPacketSteerBoat`） |
| 完整破坏方块流程 | `CPacketPlayerDigging` START → 服务端按 `getPlayerRelativeBlockHardness` 累积进度并轮询 → STOP/ABORT |
| 方块/实体交互 | `useon`（右键方块）、`use`（准星/长按使用物品）、`useair`、`interact`、`interactat`、`attack` |
| 死亡重生 | `kill` → `respawn`（`PlayerList#recreatePlayerEntity`） |
| 真实渲染层/动作导出 | 服务端脚本/命令通过自定义 `SimpleNetworkWrapper` 通道请求已连接的真实客户端离屏渲染 PNG / 导出 OBJ 并回传（**客户端代码已编译，未在本环境中做运行时验证**，见"已知限制"） |
| dump 完整状态（含内存） | `/efp dump <name> full/nbt/mem/state/history/cap`，JSON（+SNBT）与内存/字段树 |
| 脚本 | 行式 DSL（`<serverDir>/exfakeplayer/scripts/*.exfp`），`/efp script run`，支持变量/循环/条件/并发分支/断言/事件/服务器命令 |
| tick 时间控制 | Forge coremod（`IFMLLoadingPlugin` + ASM `IClassTransformer`，无需 Mixin）改写 `MinecraftServer`：`freeze/unfreeze/step <n>/rate <tps>/sprint/unsprint/stop/status`——冻结世界（脚本仍推进）、逐 tick 步进、修改 TPS、无等待快进；脚本 `wait <n> fast` |
| ActionPack 持续动作 | `key <key> once|continuous|interval <ticks>`（如 `key attack continuous`、`key use interval 4`）；`stop` 一键停止全部持续动作/按键/挖掘/使用（并取消导航）；`drop [mainhand|offhand|slot:<0-40>] [all]`；`jump` / `wakeup` |
| 服务端事件日志 | Forge 事件监听写入环形日志：join/leave/respawn/dimension/hurt/death/block_break/block_place/use_block/use_item/interact_entity/interact_entity_at/attack_entity/pickup/container_open/close/chat/advancement/sleep；脚本 `clearevents` / `waituntil event` / `assert event ... [count] [contains]` / `capture ... event <type> count\|last [field]`；命令 `/efp events` |
| 模拟客户端包级断言 | 语义化记录 title/subtitle/actionbar/sound/particle/screen/game_event，并按包类型计数；`/playsound` 走 `SPacketCustomSound`，`screen` 取 `SPacketOpenWindow` 的 `inventoryType`（如 `minecraft:chest`）；1.12.2 没有 bossbar 包；脚本 `bot assert title\|subtitle\|actionbar\|screen\|sound\|particle\|packet ...`、`capture ... title\|lastsound\|pkt:<Packet>`、`bot packets clear\|status` |
| 脚本控制流与并发 | `if/elif/else`、`while`、`break/continue`（`loop` 运行时执行）、`include`、`fork <label> { }` / `join <label> [timeout N]`；`spawn` 支持 `at / facing / in <gamemode\|dimension>` |
| 断言/观测库（GameTest 风格） | `assert blockstate`、`redstone [dir]`、`item <id\|*> count\|exists\|notexists [near ...]`、`containerempty` / `containercontains`、`entity <sel> count\|health\|holding\|inventory\|nbt\|touching`、`snapshot <name> [same\|diff <n>]`、`mspt`；玩家 `assert effect/attribute/score/advancement`；`capture inv/effect:/effectamp:/attr:/score:/adv:/raycast/mspt/tps`、`e:<sel> nbt <path>`；`assert var <name> contains <text...>`（`blocktag`/`bossbar` 在 1.12.2 明确不支持） |
| 场景夹具与确定性触发 | `fixture save/paste [at]`（方块状态 + TileEntity NBT 模板）、`fixture box`、`fixture clearitems`、`fixture playerstate save\|restore`；`trigger randomtick\|tiletick\|blockevent\|update\|removeentity`；`snapshot save/clear/list`；命令 `/efp trigger`、`/efp snapshot` |
| 服务端寻路导航 | `goto`（A*：平走 / 跳上 1 格 / 下落 ≤3 格）、`follow`、`collect`、`lookat entity [eyes\|feet\|closest]`、`raycast`；逐 tick 写入 `moveForward/yaw` 并直接 `jump()` 走真实服务端物理，`stop` 可取消导航 |

---

## 构建与运行

要求：**JDK 8**、Gradle 4.9（自带 wrapper）、ForgeGradle 3.0.197、MCP snapshot `20171003-1.12`、Forge `14.23.5.2860`。

```bash
cd 1.12.2exfakeplayer

# 构建（离线可用：MC 1.12.2 的部分下架依赖已镜像到项目内 local-repo/）
JAVA_HOME=D:/jdk8 ./gradlew build --offline -Dnet.minecraftforge.gradle.test_certs=false
# 产物: build/libs/exfakeplayer-1.12.2-0.3.0.jar（已 reobf，可直接放入服务端 mods/）

# 开发环境（可选）
JAVA_HOME=D:/jdk8 ./gradlew runServer --offline -Dnet.minecraftforge.gradle.test_certs=false
JAVA_HOME=D:/jdk8 ./gradlew runClient --offline -Dnet.minecraftforge.gradle.test_certs=false
```

说明：

- `JAVA_HOME` 必须指向 JDK 8：Gradle 4.9 无法在高版本 JDK 上运行。
- 1.12.2 的发布产物必须经过 `reobfJar`（MCP 名 → SRG 名），`build.gradle` 已用 `jar.finalizedBy('reobfJar')` 绑定；重新构建后请把新 jar 复制到 `server/mods/`（应为 `build/libs/` 文件的同一 sha256）。
- tick 时间控制不使用 Mixin，而是 Forge coremod：`src/main/java/com/lisheng/exfakeplayer/asm/`（`ExFakePlayerCorePlugin` + `MinecraftServerTransformer`），通过 jar MANIFEST 的 `FMLCorePlugin` / `FMLCorePluginContainsFMLMod: true` 注册；开发环境由 `build.gradle` 的 `runs` 块设置 `fml.coreMods.load`。
- `local-repo/` 收录了官方 maven 已下架的 1.12.2 旧依赖（scala-xml、lwjgl 2.x、launchwrapper 等）与 1.12.2 client 的 pom/classifier；`buildscript` 中配置了 aliyun 与 cleanroommc 镜像。项目自身的 `repositories` 只保留 `local-repo/` 与 aliyun（第三方镜像会对 FG 生成的 mapped 工件返回 502）。`local-repo/` 与 `server/`（离线依赖镜像与本地测试服务端）不纳入 git 跟踪。
- 运行 `runClient` 时可通过环境变量注入客户端自动化（见"远程渲染闭环"）：`EFP_CLIENT_AUTOJOIN=1`、`EFP_CLIENT_TEST_PLAYER=<name>`、`EFP_CLIENT_TARGET="host:port"`（默认 `127.0.0.1:25565`）。

### 专用测试服务端（`server/`）

`server/` 是一套可直接运行的 1.12.2 Forge 服务端：

- 服务端端口 `9942`，`online-mode=false`，`enable-rcon=true`、`rcon.port=25579`、`rcon.password=efptest`，`max-tick-time=-1`，`level-type=FLAT`。
- `server/mods/`：`exfakeplayer-1.12.2-0.3.0.jar`、`原初修真-1.12.2.jar`、`yvanchuaddon-3.0-pre1-merged.jar`（`_daofa-1.0.0.jar.disabled` 未启用）。
- 启动（后台运行时请把 stdin 重定向到 `/dev/null`，不要用 `tail -f /dev/null | java ...` 保活，避免停止后残留孤儿 `tail` 进程）：

```bash
cd server
"D:/jdk8/bin/java.exe" -Xmx2G -jar forge-1.12.2-14.23.5.2860.jar nogui < /dev/null
```

- 停止：

```bash
RCON_PORT=25579 node _test/rcon.cjs "stop"
```

### 特性回归（P0：tick 控制 / ActionPack / 控制流 / 事件与包断言；P1：断言观测库 / 夹具触发 / 导航）

服务器就绪后执行：

```bash
_test/run_feature_pack.sh
# 复制 examples/features/*.exfp 到 server/exfakeplayer/scripts/ 并依次执行：
#   P0: tick_control / action_pack / control_flow / events_packets
#   P1: p1_asserts / p1_fixtures / p1_navigation
# 环境变量：RCON_PORT（默认 25579）、EFP_SERVER_DIR（默认 server）
```

实测（`1.12.2-0.3.0`，2026-12-21，专用 1.12.2 生产服务端 + RCON 25579；连续两轮结果完全一致）：

| 脚本 | 结果 | 覆盖内容 |
| --- | --- | --- |
| `tick_control.exfp` | **PASS 39/39**（17.2s） | `tick freeze`（假人 10 tick 位移为 0）→ `tick step 5`（位移 >0.3 格）→ `tick rate 10/20` → `tick sprint` 200 tick → `wait 100 fast` → `tick stop` |
| `action_pack.exfp` | **PASS 208/208**（5.8s） | `drop all / offhand / slot:9 all`；`key attack continuous`（`attack_entity`/`hurt` 事件断言）→ `stop`；`key use once` + `key use interval 4`（`use_block`）；`stop` 后不再触发；`mine` → `block_break`；`chat` 回显 |
| `control_flow.exfp` | **PASS 48/48**（4.6s） | 运行时 `loop` + `break/continue`、`while`、`if/elif/else`、`not` 取反、`include flow_helper.exfp`、`fork mover { ... }` + `join`、嵌套 `fork/join` |
| `events_packets.exfp` | **PASS 216/216**（3.3s） | `/title`/`/playsound`/开箱（`SPacketOpenWindow`）/`/gamemode` → 语义包断言与 `capture`；`pickup`/`chat`/`join`/`leave`/`block_place` 事件；`spawn at ... facing ... in the_nether in creative` |
| `p1_asserts.exfp` | **PASS 226/226**（2.8s） | `assert blockstate/redstone/item/containerempty/containercontains/container/entity`（`count/health/holding/inventory/nbt/touching`）、玩家 `assert effect/attribute/score/advancement`、`capture inv/effect:/effectamp:/attr:/score:/adv:/mspt/tps`、`assert mspt` |
| `p1_fixtures.exfp` | **PASS 248/248**（3.6s） | `fixture save/paste [at]`（箱子内容 + 楼梯状态）、`fixture box`、`fixture clearitems`、`fixture playerstate save\|restore`（位置/背包/效果/游戏模式）、`snapshot save/same/diff/clear`、`trigger randomtick`（甘蔗 age 1/2/7）/`tiletick`（未点亮的红石火把）/`blockevent`（`SPacketBlockAction`）/`update`/`removeentity` |
| `p1_navigation.exfp` | **PASS 200/200**（5.2s） | `goto` 平地 / 跳上 1 格 / 下落、`follow` 绵羊、`collect` 钻石并自动拾取、`lookat entity ... eyes`、`capture raycast` + `raycast` 动作 |

同一轮回归（`_test/run_regression.sh`）：`smoke112.exfp` 16/16、`full112.exfp` 51/51、`lang112.exfp` 32/32、`skip112.exfp` SKIPPED（符合预期）。

### 基础回归

服务器就绪后执行：

```bash
_test/run_regression.sh
# 把 examples/*.exfp 复制到 server/exfakeplayer/scripts/ 并串行执行；
# 默认服务器目录 server（EFP_SERVER_DIR 可覆盖），RCON_PORT 默认 25579
```

实测结果（`1.12.2-0.3.0`，2026-12-21，专用 1.12.2 服务端，每次 `runId` 结果写入 `results/<runId>.json/.log/.xml` 与 `suite_<ts>.json`）：

| 脚本 | 结果 | 覆盖内容 |
| --- | --- | --- |
| `smoke112.exfp` | **PASS 16/16** | spawn / 传送 / 创造槽位 / 持久化数据 / 容器写入与读取 / 方块与血量观测 / dump |
| `full112.exfp` | **PASS 51/51** | 看向+按住移动 / 跳跃+潜行 / 真实挖掘 / 箱子：containerset + blockdata merge + openblock + menuslot + shift 点击 + close / 召唤+攻击+药水效果 / 随机控制 / 网络故障注入 / fixture + cleanup / 重连保留背包 |
| `lang112.exfp` | **PASS 32/32** | `require mod`、`set/calc/loop`、chat 断言、op、dump（history/nbt/full）、kill → dead → respawn → alive |
| `skip112.exfp` | **SKIPPED** | `require mod mod_that_does_not_exist` 时整个脚本以 SKIPPED 结束（CI 不算失败） |

---

## 命令参考（`/exfakeplayer`，别名 `/efp`）

所有命令需要 OP（权限等级 2）。1.12.2 使用扁平命令树：

```
/efp spawn <name> [x y z]            在指定位置生成假玩家（默认命令执行者位置；控制台为世界出生点）
/efp remove <name>                   移除假玩家
/efp list                            列出全部假玩家
/efp info <name>                     玩家状态快照（位置/朝向/血量 + tick/菜单/客户端统计）

/efp tick [freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status]
                                     时间控制：冻结世界（脚本仍推进）/ 步进 / 修改 TPS(1-10000) / 无等待快进 / 全部复位
/efp events [clear|<type>]           查看/清空服务端事件日志与计数
/efp trigger randomtick <x y z> [times] | tiletick <x y z> <blockId|auto> [delay]
            | blockevent <x y z> <blockId|auto> <eventId> <eventParam>
            | update <x y z> [block|state|light] | removeentity <selector>
                                     确定性世界触发：立即随机刻 / 调度方块计划刻 / 触发方块事件 / 发射更新 / 移除非玩家实体
/efp snapshot save <name> <x1 y1 z1> <x2 y2 z2> | list | clear <name>
                                     区域方块状态 + TileEntity NBT 快照（内存，重启清空；单次上限 262144 格）

/efp run <target> <action ...>       万能动作通道（与脚本动作语法一致）
/efp <action> <target> <args...>     直接以动作名开头调用，如 /efp move bot1 10 65 10
                                     （非主线程来源如 RCON 会自动切到服务器主线程执行）

/efp key <name> <tap|press|hold|down|up> <key> [times] [interval]
    key: forward/back/left/right/jump/sneak/sprint/attack/use/drop/drop_all/swap_offhand/swing/inventory
         （别名 w/s/a/d/space/shift/ctrl/q/f/e/left_click/right_click）
/efp key <name> <key> <once|continuous|interval <ticks>>   ActionPack 风格：单次 / 持续（如 attack continuous）/ 周期（如 use interval 4）
/efp stop <name>                     停止全部持续动作、按键、interval 任务、挖掘与物品使用（并取消导航）
/efp look <name> <yaw> <pitch>
/efp lookat <name> <x y z> | lookat <name> entity <selector> [eyes|feet|closest]
/efp move|teleport <name> <x y z>    瞬移
/efp goto <name> <x y z> [tol <d>] [timeout <ticks>]         A* 寻路走到坐标
/efp follow <name> <selector> [distance] [timeout <ticks>]   跟随实体
/efp collect <name> <itemId|nearest> [radius] [timeout <ticks>]  走到最近掉落物并拾取
/efp raycast <name> <x1 y1 z1> <x2 y2 z2> [none|source_only|any|water]
/efp jump <name> | wakeup <name>
/efp packets <name> clear|status
/efp mine <name> [x y z]             完整破坏流程（不指定坐标则用准星目标）
/efp use <name> [holdTicks]          准星使用物品；holdTicks 表示长按
/efp useon|place <name> <x y z> [face]
/efp attack <name> [entity]          准星或指定实体攻击（nearest/名称/UUID/类型）
/efp interact <name> [entity]        右键实体
/efp interactat <name> [entity] [rx ry rz]   带精确命中点的右键
/efp slot <name> <0-8>
/efp drop <name> [mainhand|offhand|slot:<0-40>] [all]
                                     丢弃主手/副手/指定背包槽（0-8 快捷栏、9-35 背包、36-39 盔甲、40 副手；旧写法 all 等同主手整组）
/efp swap|swapoffhand <name> | swing <name>
/efp chat|say <name> <message...>    以玩家身份广播聊天
/efp cmd|command <name> <command...> 以玩家身份执行命令

/efp openmenu|openinv <name> <inventory|crafting>
/efp openblock <name> <x> <y> <z>            真实右键方块打开容器
/efp click <name> <slot|find:item|-999> [mode]
    mode: left/right/shift/double/drop/dropall/middle
/efp drag <name> <slots 如 1,2,3 或 1-9> [left|right|middle]
/efp find <name> <itemId>
/efp close <name>
/efp recipe <name> <recipeId>        1.12.2 无 CPacketPlaceRecipe，固定返回失败
/efp button <name> <buttonId>        附魔台等菜单按钮
/efp rename <name> <text...>         铁砧重命名
/efp editbook <name> <hotbarSlot> <page1|page2|...>
/efp sign <name> <x y z> <front|back> <line1> [line2] [line3] [line4]
/efp beacon <name> <effectId|none> [secondary]
/efp trade <name> <index>
/efp pickitem <name> <inventorySlot> 1.12.2 不支持，固定返回失败

/efp kill <name> | respawn <name>
/efp gamemode <name> <survival|creative|adventure|spectator>
/efp creativegive <name> <itemId> [count] [snbt...]
/efp creativeset <name> <slot 1-45> <itemId> [count] [snbt...]
/efp ride <name> [entity] | dismount <name>
/efp vehiclemove <name> <x y z> | paddle <name> <left> <right>
/efp op <name> <true|false>
/efp dump <name> [full|nbt|mem|state|history|cap]
/efp render <name> [views|obj] [size] [front,left,...]   请求在线客户端渲染并回传

/efp script run <file> [continue] [--json] | script list | script status | script stop <runId>
```

补充说明：

- 创造槽位 `1-45` 为 1.12.2 创造物品栏编号：1-4 合成格、5-8 盔甲、9-35 主背包、36-44 快捷栏、45 副手；例如 `smoke112.exfp` 中 `creativeset 36 minecraft:diamond 5` 对应快捷栏第 0 格（`assert slot 0 minecraft:diamond`）。
- `assert slot <i>` / `capture ... slot:<item>` 使用玩家背包容器下标（快捷栏 0-8、主背包 9-35、盔甲 36-39、副手 40）。
- SNBT 示例：`creativegive bot minecraft:diamond_sword 1 {display:{Name:"Test"}}`（1.12.2 的 `display.Name` 就是普通字符串，不需要 1.20+ 的 JSON 文本组件）。
- `interactat` 的相对偏移 `rx ry rz` 相对目标实体位置；省略偏移时命中目标身体中部（约 `eyeHeight * 0.5` 高度）。
- 控制台/RCON 执行命令时，`spawn` 默认落在主世界出生点上方。
- `/efp spawn` 命令仍只接受 `[x y z]`；`facing` / `in <gamemode|dimension>` 选项仅在脚本 `spawn` 语句中提供。
- `screen` 的取值来自 `SPacketOpenWindow` 的 `inventoryType`（例如打开箱子后 `capture sc bot screen` 为 `minecraft:chest`，`assert screen chest` 按子串匹配）。
- `/efp tick` 与脚本 `tick` 等价；`/efp events` 不带参数时显示总数、各类型计数与最近 30 条。

客户端本地命令（需真实客户端在线）：

```
/efpclient render views <player> [size] [views]
/efpclient render obj <player>
/efpclient render list
```

---

## 远程渲染闭环（客户端代码已编译，未运行时验证）

当有真实客户端在线时，服务端可发起渲染/比较请求（通道 `exfakeplayer`，消息 id 0-3，超时 20 秒）：

```
/efp render rendertarget            # 默认 views 512
/efp render rendertarget obj        # OBJ+MTL+皮肤
/efp render rendertarget views 384
```

脚本动作（异步等待客户端回传）：

```text
rendertarget render views 512
rendertarget render obj
```

自动化连接（Gradle `runClient` 任务会把下列环境变量注入为系统属性；手动启动器需直接传 `-Dexfakeplayer.clienttest.*`）：

```bash
# 自动连接本机服务器但不自动渲染（配合服务端 /efp render 测试）
EFP_CLIENT_AUTOJOIN=1 JAVA_HOME=D:/jdk8 ./gradlew runClient --offline -Dnet.minecraftforge.gradle.test_certs=false

# 自动连接并渲染指定假人后退出（CI 用）
EFP_CLIENT_TEST_PLAYER=rendertarget JAVA_HOME=D:/jdk8 ./gradlew runClient --offline -Dnet.minecraftforge.gradle.test_certs=false

# 自定义连接地址（默认 127.0.0.1:25565）
EFP_CLIENT_AUTOJOIN=1 EFP_CLIENT_TARGET="host:port" ...
```

输出目录：`<客户端 gameDir>/exfakeplayer/renders/<player>_<时间戳>/`；视觉基线：`<gameDir>/exfakeplayer/baselines/<baseline>/<view>.png`（差异图与 `actual.png` 写入 `<player>_<时间戳>_compare/`）。

> 重要：1.12.2 的客户端部分（`client/ClientSetup`、`ViewRenderer` FBO 离屏渲染、`CompareRenderer` 像素比较、`ObjExporter` 模型导出）只完成了**编译验证**。本交付环境没有运行 1.12.2 dev 客户端的条件（ForgeGradle 3 的 runClient 需要 Mojang 资产/启动参数可达），因此这些功能的运行时行为需要在真实客户端上再做一次闭环验证。服务端侧在没有真实客户端时会立即返回 `no connected client available for remote render`。

---

## Java API

```java
import com.lisheng.exfakeplayer.api.*;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

// 生成（1.12.2 使用 WorldServer）
ActionResult r = ExFakePlayerApi.spawn(server, "bot1", server.getWorld(0), 0.0D, 65.0D, 0.0D);

// 获取句柄
ExFakePlayerApi.get(server, "bot1").ifPresent(bot -> {
    bot.look(0, 0);                              // 朝向 +Z
    bot.holdKey(FakeKey.FORWARD, 40);            // 按住 W 40 tick
    bot.execute("mine 10 63 5", result ->        // 异步挖掘，完成回调
            LOGGER.info("mine result: {}", result.message()));
    bot.execute("click find:minecraft:stone left");
    bot.dump("cap");
});

// 事件（Forge 主事件总线）
MinecraftForge.EVENT_BUS.register(new Object() {
    @SubscribeEvent
    public void onAction(FakePlayerActionEvent e) {
        LOGGER.info("{} -> {} = {}", e.getPlayerName(), e.getAction(), e.getActionResult());
    }
});
```

`execute()` 支持与命令/脚本完全一致的动作语法，返回 `ActionResult`（`SUCCESS` / `STARTED` / `FAILED` / `CANCELLED` + `message()` + `data()`）。
其他 API：`ExFakePlayerApi.remove(server, name)`、`list(server)`、`runScript(server, scriptName, source, initiator, failFast)`。

---

## 测试扩展 SPI（插件）

其他模组无需修改本框架源码，即可通过 `com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin` 扩展动作/断言/capture/夹具。加载方式（可同时使用，按 `id()` 去重）：

- **Forge 事件**：在 `MinecraftForge.EVENT_BUS` 监听 `ExFakePlayerTestPluginEvent`（在 `FMLServerStartingEvent` 阶段发布一次，早于任何命令/脚本执行）：

  ```java
  @Mod.EventBusSubscriber(modid = "mymod")
  public final class MyEvents {
      @SubscribeEvent
      public static void onTestPlugins(ExFakePlayerTestPluginEvent event) {
          event.register(new MyTestPlugin());
      }
  }
  ```

- **ServiceLoader**：在 jar 内提供 `META-INF/services/com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin`，内容为实现类全限定名（public 无参构造器）。

插件在 `TestExtensions` 上注册（Java 8 写法）：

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
                // args = [player, op, value]（按插件约定解析）；服务器级断言时 ctx.player() 为 null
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

内置动作/断言/夹具优先；插件建议使用带命名空间的名字（如 `mymod:xxx`）避免冲突。1.12.2 版**没有**内置的 `yvanchuxiuzhen`/法宝插件集成（`lang112.exfp` 只用 `require mod yvanchuxiuzhen` 验证跨模组存在性）；针对修真模组的扩展动作请通过该 SPI 实现。

---

## 脚本 DSL

脚本目录：`<serverDir>/exfakeplayer/scripts/`，扩展名 `.exfp`。运行时结果写入 `scripts/results/<runId>.log`（以及 `.json`/`.xml`）。

```text
# 注释
despawn demo_bot
spawn demo_bot at 2 200 2          # 指定坐标生成（支持 facing yaw [pitch] / in <gamemode|dimension>）
wait 20                            # 等待 20 tick
server gamemode creative demo_bot  # 服务器控制台执行原版命令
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
demo_bot assert packet SPacketChangeGameState count >= 1
capture evn event attack_entity count
capture ttl demo_bot title

# P1：GameTest 风格断言 / capture / 夹具 / 触发 / 快照 / 导航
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
demo_bot fixture save tpl1 4 200 4 5 200 5  # 区域模板（方块+TileEntity NBT）
demo_bot fixture paste tpl1 at 0 203 0
demo_bot fixture box 3 203 3 5 205 5         # barrier 空心壳（可加 blockId）
demo_bot fixture clearitems 32
demo_bot fixture playerstate save ps0
demo_bot fixture playerstate restore ps0
snapshot save snap1 0 203 0 1 203 1
demo_bot assert snapshot snap1 diff 1
snapshot clear snap1
demo_bot trigger randomtick 6 201 6 5        # 立即执行 5 次方块随机刻
demo_bot trigger tiletick 5 200 1 auto 0     # 调度方块计划刻（延迟 tick）
demo_bot trigger blockevent 4 200 2 auto 1 1 # 触发方块事件（音符盒等）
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

- 全局：`spawn <name> [at x y z] [facing yaw [pitch]] [in <gamemode|dimension>]`、`despawn <name>`、`wait <ticks> [fast]`、`say <text>`、`log <text>`、`stop`、`server <command...>`、`require mod <modId>`、`assert ...`
  - `require mod <modId>`：模组未加载时脚本以 `SKIPPED` 结束（CI 视为跳过，不算失败）
  - `<name> <action ...>`：玩家作用域，执行与命令/脚本相同的动作
  - 全局时间/事件/触发/快照语句：`tick <freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status>`、`clearevents`（或 `events clear`）、`trigger <randomtick|tiletick|blockevent|update|removeentity> ...`、`snapshot save <name> <x1 y1 z1> <x2 y2 z2> | snapshot clear <name> | snapshot list`
  - `wait <ticks> fast`：开启 sprint 直到 N tick 跑完，随后恢复之前的 sprint 状态（脚本结束/停止时也会恢复）
  - `trigger` 与 `snapshot` 也可作为玩家动作 `bot trigger ...` 调用（作用于该假人所在世界）
- 流程控制与并发（解析期编译为跳转；`}` 与 `elif`/`else` 可写在同一行）
  - `if <条件> { ... } elif <条件> { ... } else { ... }`、`while <条件> { ... }`、`loop <count> [as <var>] { ... }`（运行时计数循环）
  - `break` / `continue`（仅限循环体内）；循环回跳超过 200000 次判为死循环并失败
  - `include <file>`：解析期把同目录脚本展开进来（最多 8 层嵌套、循环 include 报错）
  - `fork <label> { ... }` 启动并发分支（独立 runId/结果文件/pc 状态，继承父脚本变量的副本，**分支内修改的变量不回传**；共享世界与假玩家）；`join <label> [timeout <ticks>]` 等待分支结束（默认 600 tick）：分支 `COMPLETED` 且无失败才通过，否则主脚本失败；主脚本结束时未 join 的分支会被停止
  - 条件语法与 `waituntil` 相同（`var`/`block`/`blocknbt`/`entity`/`container`/`event`/`item`/`blockstate`/`redstone`/`snapshot`/`mspt`/`containerempty`/`containercontains` 或 `<player> <assert条件>`），支持前缀 `not` 取反
- 变量：`set <name> <value...>`、`calc <name> <expr...>`（`+ - * / %`、括号、一元正负）、`capture <var> ...`
  - 玩家 capture 字段：`x/y/z/yaw/pitch/health/food/xp/selectedslot/vehicle/dimension/gamemode/alive`、`slot:<itemId>`、`count:<itemId>`、`pd:<persistentKey>`、`cap:<name>`（先匹配插件 capture 前缀，未匹配则作为实体持久化数据键读取）、`state:<snapshotKey>`
    - P1 新增：`inv`（确定性紧凑 JSON，如 `{"selected":0,"slots":{"0":"minecraft:apple x5"}}`）、`effect:<effectId>`（剩余 tick）、`effectamp:<effectId>`（等级，无则 -1）、`attr:<attributeId>`（属性当前值，如 `minecraft:generic.movement_speed`）、`score:<objective>`、`adv:<advancementId>`（`1`/`0`）
    - 客户端包语义：`title`、`subtitle`、`actionbar`、`screen`（`SPacketOpenWindow` 的 `inventoryType`，如 `minecraft:chest`）、`lastsound`、`lastparticle`、`lastbossbar`（1.12.2 恒为空）、`pkt:<PacketSimpleName>`（自 spawn 或 `packets clear` 起的收包计数）
  - 服务器级 capture：`capture <var> mspt`（最近 100 tick 平均 MSPT）、`capture <var> tps`（由 MSPT 估算）、`capture <var> raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]`（`blockId@x,y,z/face` 或 `miss`）
  - capture 事件：`capture <var> event <type> count`（自上次 `clearevents` 起条数）、`capture <var> event <type> last [summary|tick|<data字段>]`
  - 世界观测：
    - `capture <var> e:<selector> health|alive|name|x|y|z|effect:<effectId>|effectamp:<effectId>|nbt <nbtPath>` — `effect:` 返回剩余 tick（无效果为 0），`effectamp:` 返回等级（无效果为 -1）；`nbt` 读取 `writeToNBTOptional` 后的实体 NBT
    - `capture <var> block <x> <y> <z> <nbtPath>` — 读取方块实体 NBT（含 `ForgeData`），路径用点号与 `[n]` 列表下标，如 `ForgeData.foo`、`Items[0].id`
    - `capture <var> container <x> <y> <z> <slot>` — 容器槽位物品 id（空槽为 `minecraft:air`）
  - 替换：`${name}`（未定义会原样保留 `${name}` 并通常导致后续断言失败）、`${tick}`（当前服务器 tick）、`${rand:min:max}`
- 选择器：`@e/@p/@a` 加 `[tag=,type=,name=,limit=,r=/distance=,sort=]`（`type` 支持 `!` 取反；其他参数忽略）。1.12.2 原版没有 `/tag` 命令（实体标签用 `/scoreboard players tag` 或 summon NBT 的 `Tags`）；脚本中筛选假玩家用 `name=bot`。未指定半径时扫描当前世界全部已加载实体与假玩家，按到观察原点（发起者或第一个假玩家）的距离排序。
- 断言：
  - `assert var <name> [op] <value>` — op：`= == != > >= < <=`；两侧都能解析为数字时按数值比较，否则字符串忽略大小写比较；`assert var <name> contains <text...>` 子串匹配（多词以空格拼接）
  - `assert block <x> <y> <z> <blockId>`；`assert blockstate <x> <y> <z> <prop=value> [prop=value ...]` — 逐属性校验 1.12.2 方块状态（失败时列出可用属性/可选值）
  - `assert redstone <x> <y> <z> [<direction>] <op> <power>` — 无方向时取六个方向邻接信号的最大值，带方向时为该方向邻居对当前格发出的信号
  - `assert blocknbt <x> <y> <z> <nbtPath> [op] <value>`
  - `assert item <itemId|*> count <op> <n> [near <x> <y> <z> [radius]]` / `assert item <itemId|*> exists|notexists [near ...]` — 统计掉落物实体总物品数（默认全图，`near` 半径缺省 8）
  - `assert container <x> <y> <z> <slot> <itemId|empty>`；`assert containerempty <x> <y> <z>`；`assert containercontains <x> <y> <z> <itemId> [count <op> <n>]`
  - `assert entity <selector> exists|notexists|count <op> <n>|health <op> <value>|effect <effectId> <op> <ticks>|holding <itemId|offhand:<itemId>>|inventory <itemId> [minCount]|nbt <nbtPath> [<op>] <value>|touching <x> <y> <z>` — `inventory` 支持玩家背包与 `EntityVillager` 背包；`touching` 判断实体碰撞箱与方块碰撞箱相交
  - `assert snapshot <name> [same|diff <n>]` — 与 `snapshot save` 保存的状态比较（方块状态 + TileEntity NBT 逐位置比较，列出 ≤8 条差异样例）
  - `assert mspt <op> <value>` — 最近 100 tick 平均 MSPT 断言
  - `assert event <type> [count <op> <n>] [contains <text...>]` — 事件断言（默认 count >= 1；`contains` 须放在最后）
  - `assert chat <text>` / `assert chatnot <text>`（检查所有假玩家模拟客户端收到的聊天，含 actionbar 标记）
  - `assert blocktag ...` / `assert bossbar ...` — 1.12.2 不支持，返回明确失败信息（"block tags are not available in Minecraft 1.12.2" / "bossbar packets are not available in Minecraft 1.12.2"）
  - `assert render [player] <view> <baseline> <threshold>` — 请求在线客户端离屏渲染单视图并与基线 PNG 比较（未运行时验证）
  - 插件断言：`assert <pluginAssertName> ...`
  - 注：只依赖世界/服务器状态的断言（`item`/`container`/`containerempty`/`containercontains`/`blockstate`/`blocktag`/`redstone`/`snapshot`/`mspt`/`entity`/`event`/`blocknbt`/`var`/`chat`/`chatnot`）既可写成顶层 `assert ...`，也可以加前缀 `<bot> assert ...`（两者等价）
  - 事件类型（`EventLog`，自上次 `clearevents` 起计数，最近 1024 条环形缓冲）：`join`、`leave`、`respawn`、`dimension`、`hurt`、`death`、`block_break`、`block_place`、`use_block`、`use_item`、`interact_entity`、`interact_entity_at`、`attack_entity`、`pickup`、`container_open`、`container_close`、`chat`、`advancement`、`sleep`
- 玩家断言（`<name> assert <...>`）：
  `alive|dead|held <item>|inv <item> [count]|slot <i> <item>|menuslot <i> <item>|cursor <empty|itemId>|menu <name>|health <op> <value>|pos <x> <y> <z> [tol]|block <x y z> <id>|chat <text...>|chatnot <text...>|title|subtitle|actionbar <text...>|screen <idContains>|sound <idContains> [count <op> <n>]|particle <idContains> [count <op> <n>]|packet <PacketSimpleName> [count <op> <n>]|effect <effectId> [amp <op> <n>] [duration <op> <n>]|attribute <attributeId> <op> <value>|score <objective> <op> <value>|advancement <advancementId>`
  - `dead` 以 `player.isDead || getHealth() <= 0` 判定（1.12.2 玩家死亡时 `isDead` 不会置位）
  - `menu <name>` 按 `openContainer` 类简单名包含匹配（如 `ContainerPlayer`、`ContainerChest`、`ContainerWorkbench`）
  - `inv <item> [count]`：省略 count 时要求数量 > 0，给出 count 时要求 ≥ count
- 测试状态控制（玩家动作）：
  - ActionPack：`key <key> once|continuous|interval <ticks>`、`stop`（停止全部持续动作/按键/interval 任务/挖掘/使用；若在导航中则同时取消导航）、`drop [mainhand|offhand|slot:<0-40>] [all]`、`jump`、`wakeup`、`packets clear|status`
  - 导航与射线：`goto <x y z> [tol <d>] [timeout <ticks>]`、`follow <selector> [distance] [timeout <ticks>]`、`collect <itemId|nearest|any|*> [radius] [timeout <ticks>]`、`lookat entity <selector> [eyes|feet|closest]`、`trigger <...>`、`raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]`
  - `useair [times]` — 直接发送 `CPacketPlayerTryUseItem`，不做射线，保证在空气中右键
  - `sneak <on|off|toggle>` — 通过真实 `CPacketEntityAction` 显式控制潜行
  - `pdset <key> <value>` / `pdget <key>` — 实体持久化 NBT（`Entity#getEntityData()`，即 ForgeData）；值自动识别 bool/int/long/double/string
  - `blockdata merge <x> <y> <z> <snbt>` — 等价于 `/data merge block`（写入 `TileEntity` NBT 后标脏并同步）
  - `containerset <x> <y> <z> <slot> <item> [count] [snbt]` — 写入/清空容器槽位（`empty`/`air` 清空）
  - `cooldown clear [itemId|all]` — 通过反射 `CooldownTracker` 清空物品冷却
  - `fixture platform <radius>` — 在假人脚下（`floor(y)-1` 层）生成半径 `radius` 的石头平台（radius 限制在 0-16）
  - `fixture arena [radius]` — 清天气/时间、难度 NORMAL、关闭 `doMobSpawning/doDaylightCycle/doWeatherCycle/mobGriefing`，并生成隔离平台（默认半径 8）
  - `fixture player` — 清空背包/盔甲/副手/光标、清除药水效果与火焰、回满血、重置饥饿/经验/潜行/疾跑/移动输入、清空实体持久化数据，并传送回世界出生点
  - `fixture playerdata` — 移除假玩家（服务端保存数据）、删除 `<worldDir>/playerdata/<uuid>.dat(.dat_old)` 后以同一 UUID、坐标、维度与游戏模式重新登录
  - `fixture save <name> <x1 y1 z1> <x2 y2 z2>` / `fixture paste <name> [at <x y z>]` — 保存/粘贴区域模板（方块状态 + TileEntity NBT；`min` 角落对齐；缺省回原位置；上限 262144 格；仅内存，重启清空）
  - `fixture box <x1 y1 z1> <x2 y2 z2> [blockId]` — 生成长方体空心壳（默认 `minecraft:barrier`）
  - `fixture clearitems [radius]` — 清除假人周围掉落物实体（默认 16，范围 1-128）
  - `fixture playerstate save|restore <name>` — 保存/恢复假人完整玩家 NBT（位置/朝向/背包/效果/生命/经验/模式等；恢复时显式应用 `playerGameType` 并重发选中槽位/位置同步与背包同步）
  - `cleanup entities tag:<tag>|type:<entityId>|@e[...]` — 移除匹配实体（跳过所有玩家，范围为当前世界已加载实体）
  - `cleanup blocks <x1> <y1> <z1> <x2> <y2> <z2>` — 区域填充空气（上限 32768 格）
  - `random seed <long>` / `random next <double>` — 测试专用随机控制（详见下文）
  - `net delay <ticks> [jitter]` / `net reorder <on|off>` / `net clear` / `net status` — 模拟客户端出站包延迟、抖动与同 tick 乱序；`net clear` 立即投递积压包
  - `disconnect` / `reconnect` — 断开假玩家连接；或断开后用同一 UUID/位置/游戏模式重新登录，验证 playerdata/背包与状态重连同步
  - `render [target] [views|obj] [size] [views]` — 异步请求在线客户端渲染
- 条件等待：`waituntil <condition...> [timeout <ticks>]`（默认 600 tick），可复用 `block/blockstate/blocknbt/redstone/item/container/containerempty/containercontains/entity/var/event/chat/chatnot/snapshot/mspt` 与玩家断言条件（`waituntil bot alive`、`bot waituntil pos ...`）
- 失败策略：默认遇到失败立即停止（`/efp script run <file>`）；`/efp script run <file> continue` 继续执行。

示例：`examples/features/`（P0：`tick_control.exfp`、`action_pack.exfp`、`control_flow.exfp` + `flow_helper.exfp`、`events_packets.exfp`；P1：`p1_asserts.exfp`、`p1_fixtures.exfp`、`p1_navigation.exfp`，配套 `_test/run_feature_pack.sh`）；基础回归：`examples/smoke112.exfp`（最小冒烟）、`examples/full112.exfp`（完整动作回归）、`examples/lang112.exfp`（DSL/循环/断言语义，`require mod yvanchuxiuzhen`）、`examples/skip112.exfp`（跳过示例）。

---

## 结构化结果与 CI

每次运行在日志旁输出机器可读结果：

- `results/<runId>.json` — 运行状态（`COMPLETED`/`FAILED`/`STOPPED`/`SKIPPED`）、成功/失败数、耗时（ticks 与 ms）、文件路径，以及 `cases[]`：
  每个用例含 `line`、`type`、`name`、`status`（`OK`/`FAILED`/`CANCELLED`/`SKIPPED`）、`message`、`startTick`/`endTick`/`durationTicks`；断言另含 `actual`/`expected`/`op`（同时合并到 case 顶层与 `data` 内）。
- `results/<runId>.xml` — JUnit XML（`<testsuite>`，每个用例一个 `<testcase>`；失败为 `<failure>`，取消为 `<skipped>`）。

机器可读启动回执（单行 JSON，含 `runId` 与 `json` 结果文件路径）：

```text
efp script run <file> --json [continue]
```

顺序执行 CI 套件（上一个脚本结束后才启动下一个；任一失败返回非 0）：

```bash
node _test/run_suite.cjs smoke112.exfp full112.exfp
# 环境变量：RCON_HOST / RCON_PORT（默认 25575，1.12.2 测试服请设 25579）/ RCON_PASS / EFP_SUITE_TIMEOUT
# 逐个输出 PASS/FAIL/SKIP，失败时给出脚本行号与 actual/expected；
# 汇总写入 results/suite_<ts>.json，任一失败/超时退出码为 1
```

说明：`--json` 与 `continue` 可组合（`--json continue` 失败后继续）。套件刻意串行——脚本按固定名字 spawn/despawn 假人，并发运行会互相干扰。带 `require mod <id>` 的脚本在缺少模组时输出 `SKIP`，不会让套件失败。

- `_test/run_regression.sh` 会把 `examples/` 下的 4 个基础脚本复制到 `server/exfakeplayer/scripts/` 并跑完整套件（`RCON_PORT` 默认 25579，服务器目录默认 `server`，可用 `EFP_SERVER_DIR` 覆盖）。
- `_test/run_feature_pack.sh` 会把 `examples/features/` 下的 P0+P1 特性脚本复制到 `server/exfakeplayer/scripts/` 并串行执行 7 个脚本（环境变量同上）。

### 故障注入与确定性随机

- `random seed <long>` 反射改写假玩家所在 `world.rand` 的 `AtomicLong` 内部种子：`(seed ^ 0x5DEECE66DL) & (2^48-1)`。
- `random next <double>` 让下一次 `nextDouble()` 落到目标附近：固定目标 53 位尾数的低 27 位，枚举 2^21 个低位候选并反推两代 LCG 状态，选最接近目标值者写入状态并报告预测值（误差 ≤ 2^-26，通常精确命中）；`java.util.Random` 的 53 位输出并非所有值都可达。
- `net delay/reorder` 把 Clientbound 包积压在模拟客户端中延迟投递（同一 tick 内可选倒序），传送确认也会一起延迟。`full112.exfp` 中在延迟+抖动+乱序后执行 `net clear` 恢复。
- `reconnect` 移除玩家后立即用同一离线 UUID、位置与游戏模式重新登录；playerdata（背包）与世界容器保持（`full112.exfp` 断言重连后背包里的钻石仍在）。

---

## dump 输出

`/efp dump <name> full` 在 `<serverDir>/exfakeplayer/dumps/` 生成 JSON：`{dumpedAt, serverTick, kind, identity, data}`。

- `identity`（每次 dump 都包含）：`name`/`uuid`/`entityId`/`dimension`/`x`/`y`/`z`/`yaw`/`pitch`/`alive`/`health`/`maxHealth`/`absorption`/`food`/`saturation`/`xpLevel`/`gameMode`/`selectedSlot`/`onGround`/`sneaking`/`sprinting`/`ticksExisted`、`effects[]`、`tags[]`、`inventory`（非空槽位，含 item/count/meta/nbt）、`persistentData`（`getEntityData()` 即 ForgeData）
- `dump full`：`data` 含 `nbt`（`writeToNBT` 全量）、`state`（controller 快照）、`menu`（当前容器槽位快照）、`memory`（JVM 内存：used/total/max、内存池、uptime、线程数）、`history`（最近动作）、`client`（模拟客户端统计：`receivedPackets`/`ackedTeleports`/`selectedSlot`/`disconnected`/`currentScreen`/`recentScreens`/`chatTail`）；同时写出 `*_full.snbt`
- `dump nbt`：`data.nbt` + `*_nbt.snbt`
- `dump mem`：`data.memory`
- `dump state`：`data.state` + `data.menu`
- `dump history`：`data.history`
- `dump cap`：`data.note` + `data.persistentData`（1.12.2 没有 attachment 系统，实体持久化数据即 `getEntityData()`）

---

## 实现原理（重要）

1. **真实玩家加入**：`new EntityPlayerMP(server, world, new GameProfile(uuid, name), new PlayerInteractionManager(world))` → `new NetHandlerPlayServer(server, simNet, player)` → `PlayerList#initializeConnectionToPlayer(simNet, player, handler)`，随后传送到目标坐标。离线 UUID 由 `OfflinePlayer:<name>` 生成，跨 spawn/despawn 稳定。
2. **模拟客户端**：`SimulatedNetworkManager extends NetworkManager`，向 `channel` 字段反射注入 `EmbeddedChannel`，并调用 `NetworkDispatcher.allocAndSet(this)`、把其 `connectionType` 枚举字段设为 `MODDED`（否则 Forge 在登录阶段发配方书时 NPE）；重写 `sendPacket`（含 listener 重载）/`isChannelOpen`/`closeChannel`/`getRemoteAddress`/`isEncrypted`。自动处理 `SPacketPlayerPosLook`（回 `CPacketConfirmTeleport` → `processConfirmTeleport`），记录 `SPacketChat`（`ChatType.GAME_INFO` 记为 actionbar）、`SPacketOpenWindow`、`SPacketHeldItemChange`、`SPacketDisconnect`。故障注入模式下出站包进入延迟队列，由每 tick 的 `tick(serverTick)` 或 `clearNetworkFault()` 投递。
3. **tick 驱动**：`ServerTickEvent.START` → `TickControl.beginTick()` 判定本 tick 是否活跃 → `FakePlayerManager.tickPre()`：`keys.preTick()` 写入移动输入并 `setAIMoveSpeed`（读取 `MOVEMENT_SPEED` 属性，疾跑 ×1.3），接地时触发 `player.jump()`，`tickNavigation()` 驱动寻路，随后调用 `player.onUpdateEntity()` 运行玩家物理/碰撞/坠落（1.12.2 世界里 `EntityPlayerMP.onUpdate` 不做物理）。`END` → 仅在 tick 活跃时执行 `tickPost()`：动作调度器、按键计时、模拟客户端延迟队列、`player.connection.processPlayer(CPacketPlayer.PositionRotation)` 回报位置（走真实的移动校验/落地/坠落伤害路径）；`ScriptManager.tick()` 与 `RenderRequests.tick()` 无论冻结与否都推进。
4. **按键**：移动键（forward/back/left/right/jump/sneak/sprint）写入输入；动作键（attack/use/drop/drop_all/swap_offhand/swing/inventory）直接调用 `PlayerActions`。ActionPack 的 `once`/`continuous`/`interval` 通过 `ActionScheduler` 周期任务或 `CPacketEntityAction` 重复触发。
5. **破坏流程**：`CPacketPlayerDigging` START 后按 `getPlayerRelativeBlockHardness` 累积进度并轮询，方块变为空气（或超时）后由服务端 `processPlayerDigging` 完成破坏与掉落；完成后再发 STOP/ABORT。`stop` 会中止正在进行的挖掘/长按使用。
6. **GUI**：`CPacketClickWindow`（真实 `windowId`/`actionNumber`/`ClickType`/点击物品）→ `NetHandlerPlayServer#processClickWindow` → `Container#slotClick`；`close` 走 `CPacketCloseWindow`；`openmenu crafting` 在假人面前临时放置工作台并右键打开，容器切换/关闭后自动恢复原方块。
7. **数据包构造/读取**：ForgeGradle userdev 的 MCP 环境中部分 `CPacket*`/`SPacket*` 带 Forge 添加的便捷构造器/getter，而生产服务端 jar 只有原版构造器、没有 getter。所有数据包统一通过 `Packets` 工厂（无参构造 + 反射写字段）与 `Packets.read(packet, "mcpName", "field_srg")`（按 MCP 名、SRG 名依次查找，沿类继承链搜索）构造和读取，因此在 `runServer` 与生产 jar 上行为一致。
8. **其他生产环境适配**：`GameType` 通过遍历 `values()` 匹配名字（生产环境无 `getByName`）；物品冷却通过反射 `EntityPlayer` 的 `CooldownTracker` 类型字段再清空其内部 `Map`；玩家死亡判断使用 `isDead || getHealth() <= 0`。
9. **远程渲染闭环**：`SimpleNetworkWrapper` 通道 `exfakeplayer` 注册消息 id 0-3（渲染请求/比较请求/渲染结果/比较结果，内容为 UTF-8 字符串编码）。服务端 `RenderRequests` 保存请求表（超时 400 tick = 20 秒），选择第一台非假人的在线客户端发送；客户端 `ClientSetup` 在客户端 tick 中取任务，`ViewRenderer` 用 FBO 离屏渲染多视图 PNG、`CompareRenderer` 记录/比较基线、`ObjExporter` 从 `ModelPlayer` 导出 OBJ+MTL+皮肤，结果通过通道回传给命令者或脚本回调。
10. **tick 时间控制（ASM coremod，替代 Mixin）**：`ExFakePlayerCorePlugin`（`@IFMLLoadingPlugin`，`@TransformerExclusions("com.lisheng.exfakeplayer.asm.")`）通过 jar MANIFEST 的 `FMLCorePlugin` + `FMLCorePluginContainsFMLMod: true` 注册（dev 环境由 `build.gradle` 的 `fml.coreMods.load` 加载），返回 `MinecraftServerTransformer`（ASM5 API，`ClassWriter(COMPUTE_MAXS)`），只改写 `net.minecraft.server.MinecraftServer` 两处：① 在 `updateTimeLightAndEntities`/`func_71190_q` 头部注入 `if (!TickControl.allowTickChildren()) return;`——冻结且无 step 预算时世界/实体/方块实体停止 tick，但 `ServerTickEvent`、脚本与命令仍按服务器循环推进；② 在 `run()` 中把 `Thread.sleep(J)V` 替换为 `TickControl.sleep(J)V`（sprint 时直接返回）并把 `ldc2_w 50L` 常量替换为 `TickControl.tickPeriodMs()J`（sprint = 1ms；自定义速率 = `max(1, round(1000/rate))` ms；默认 50ms）。`TickControl` 同时统计最近 100 tick 的平均 MSPT（反射 `tickTimeArray`/`field_71311_j`），`ServerTickEvent.START` 调 `beginTick()` 判定本 tick 是否驱动假玩家，`END` 仅在活跃时 `tickPost()`。`stop`/停服复位为 20 TPS 默认常量（50ms）。
11. **服务端事件日志**：`ServerEventLogger`（`@Mod.EventBusSubscriber` 静态 `@SubscribeEvent` 方法）监听 1.12.2 Forge 事件：`PlayerLoggedInEvent/PlayerLoggedOutEvent/PlayerRespawnEvent/PlayerChangedDimensionEvent/LivingHurtEvent/LivingDeathEvent/BlockEvent.BreakEvent/BlockEvent.EntityPlaceEvent/PlayerInteractEvent.RightClickBlock/RightClickItem/EntityInteract/EntityInteractSpecific/AttackEntityEvent/EntityItemPickupEvent/PlayerContainerEvent.Open/Close/ServerChatEvent/AdvancementEvent/PlayerSleepInBedEvent`；方块/物品/实体 id 分别通过 `Block.REGISTRY.getNameForObject`、`Item.REGISTRY.getNameForObject`、`EntityList.getKey` 读取（`ChatType` 之外的 1.12 维度名按 0/-1/1 映射）；`PlayerActions.chat` 在广播前手动发布 Forge `ServerChatEvent`（可被监听/取消/改写），模拟客户端记录 `SPacketChat`（含 actionbar）。事件写入 `EventLog`（每服务器一个，环形 1024 条 + 类型计数，`server.getTickCounter()` 打 tick 戳，`clearevents` 清空）。
12. **模拟客户端包语义记录**：`SimulatedNetworkManager` 在投递每个包时统计简单类名计数并解析语义：`SPacketTitle`（`type`/`field_179812_a` 映射 TITLE/SUBTITLE/ACTIONBAR/CLEAR/RESET，`message`/`field_179810_b`）、`SPacketSoundEffect`（`sound`/`field_186979_a`）、`SPacketCustomSound`（`soundName`/`field_149219_a`——1.12.2 `/playsound` 实际发送的是这个包）、`SPacketParticles`（`particleType`）、`SPacketOpenWindow`（`inventoryType`/`field_148907_b` → `currentScreen`）、`SPacketChangeGameState`（`state`/`field_149140_b`、`value`/`field_149141_c` 映射 change_game_mode/win_game/start_raining 等），写入 `packetNotes`（最近 256 条）与 `latestTitle/Subtitle/Actionbar` 缓存；`packets clear` 清空计数与语义缓存。
13. **脚本控制流**：`ScriptParser` 改为「行 → AST → 带跳转地址的扁平指令」：`if/elif/else`、`while`、运行时 `loop`、`break/continue` 编译为 `JUMP`/`JUMP_IF_FALSE`（条件 token 存于 `ScriptOp.cond`，运行时复用 `waituntil` 求值并支持 `not`；回跳超过 200000 次判死循环）；`include` 在解析期展开（最多 8 层、循环包含报错）；`fork <label>` 在 `ScriptManager.startFork` 中创建独立 `ScriptRunner`（自己的 runId/结果文件/变量副本，共享 `branches` 表支持嵌套 fork），`join` 轮询分支状态并传播失败，主脚本 `finish` 时停止仍未结束的分支。`}` 与 `elif`/`else` 同行写法在词法阶段拆行。（受 Java 8 限制，全部用匿名类/传统语法实现。）
14. **ActionPack 与选择器**：`KeySimulator` 新增 `once`（use=准星右键、attack=准星攻击）、`continuous`（攻击每 5 tick 一次、使用保持长按）与 `interval <ticks>`（首次立即执行、周期调度）及 `stopAll`（松开按键、取消 hold/press/interval/连击任务、`abortActiveMine`、`endUse`，并取消导航）；`PlayerActions.drop(target, all)` 主手走真实 `CPacketPlayerDigging`（DROP_ITEM/DROP_ALL_ITEMS），副手（容器槽 40）/`slot:N` 直接切分背包堆叠并调用 `player.dropItem(dropped, false, true)`（自带 40 tick pickupDelay、thrower 与抛出速度，避免被假人立即捡回）；`jump` 在接地且 `motionY <= 0` 时调用 `player.jump()`，`wakeup` 走 `wakeUpPlayer`；`SelectorUtil` 解析 `@e/@p/@a[...]`（tag/type/name/limit/r|distance/sort，支持 `!` 取反）并扫描 `world.loadedEntityList` 与假玩家；`PlayerActions.teleport`、`FakePlayerManager.spawn`、`FixtureActions.restorePlayerState` 在 `setPositionAndRotation`/`setPositionAndUpdate` 之后补一次 `player.setPosition(posX, posY, posZ)` 同步 `boundingBox`（1.12.2 的这两个方法不更新 AABB）。`/efp run`/直接动作命令如来自 RCON 等非主线程，会 `server.addScheduledTask` 切回主线程执行，避免 `PacketThreadUtil.checkThreadAndEnqueue` 抛出 `ThreadQuickExitException`。
15. **P1 断言/观测库**：`ScriptRunner` 新增 `TRIGGER`/`SNAPSHOT` 指令与一组服务端/玩家断言：`blockstate` 通过 `IBlockState.getPropertyKeys`/`IProperty.parseValue` 校验并输出可选值；`blocktag` 明确失败（1.12.2 无方块标签）；`redstone` 对六个 `EnumFacing` 计算 `world.getRedstonePower(pos.offset(f), f)` 的最大值，定向时取对应方向；`item` 统计 `EntityItem` 总物品数（`ItemSpec.matches`，支持 `*`）；`container*` 走 `IInventory`；`entity` 断言用 `SelectorUtil` 选择，字段 `count/health/holding/inventory/nbt/touching`：`holding` 用 `ItemSpec.matches` 匹配主手/副手，`inventory` 支持玩家背包与 `EntityVillager` 背包，`nbt` 通过 `writeToNBTOptional(new NBTTagCompound())` + 通用 NBT 路径取值与比较，`touching` 用 `IBlockState.getBoundingBox(world,pos).offset(pos)` 与 `getEntityBoundingBox()` 相交判定；玩家 `effect`（`PotionEffect` + `Potion` 注册表）、`attribute`（`SharedMonsterAttributes` 静态字段映射 + `getEntityAttribute`）、`score`（`Scoreboard.getOrCreateScore`）、`advancement`（`AdvancementManager.getAdvancement` + `PlayerAdvancements.getProgress`）；`capture` 新增 `inv`（确定性紧凑 JSON）、`effect:`/`effectamp:`/`attr:`/`score:`/`adv:`、`raycast`（`world.rayTraceBlocks(from, to, fluid, false, false)`，`blockId@x,y,z/face` 或 `miss`）、`mspt`/`tps`（`TickControl.averageMspt` 反射最近 100 tick 平均）、客户端语义字段 `title/subtitle/actionbar/screen/lastsound/lastparticle/pkt:<name>` 与 `event <type> count|last [field]`。只依赖世界/服务器的断言在 `<bot> assert ...` 时由 `isServerOnlyAssert` 转交服务端实现（含 `chat`/`chatnot`）。
16. **夹具、确定性触发与快照**：`RegionTemplates` 以 `IBlockState[]` + `TileEntity.writeToNBT(new NBTTagCompound())` 保存模板，粘贴时 `world.setBlockState(cursor, state, 2)` 后把复制的 NBT（重写 x/y/z）`readFromNBT` 回去并 `markDirty()`；`SnapshotStore` 同结构逐位置比较方块状态（`==`）与 TileEntity NBT 的自定义递归 `nbtEquals`（1.12.2 `NBTTagCompound` 没有 `equals`：比较 key 集合并递归比较 `NBTTagList`/基础标签），给出差异计数与 ≤8 条样例；`FixtureActions` 新增 `box`（默认 `minecraft:barrier` 空心壳，`setBlockState(..., 3)`）、`clearitems`（`getEntityBoundingBox().grow(r, r, r)` + `getEntitiesWithinAABB(EntityItem.class, box)` 后 `setDead` + `removeEntity`——1.12.2 的 `AxisAlignedBB.expand` 只向正方向扩展，必须用 `grow`）、`playerstate`（`player.writeToNBT(tag)` / `readFromNBT(saved.copy())`，显式 `GameType.getByID(playerGameType)` + `setGameType`，重发 `SPacketHeldItemChange`、`setPlayerLocation` 并在之后 `setPosition` 同步 AABB、`inventoryContainer.detectAndSendChanges()` 与已打开容器同步）；`WorldTriggers` 直接调用 `state.getBlock().randomTick(world, pos, state, world.rand)`（每次循环重读当前状态）、`world.scheduleUpdate`、`world.addBlockEvent`、`notifyNeighborsOfStateChange`/`updateComparatorOutputLevel`/`checkLight`，`removeentity` 通过 `SelectorUtil` 跳过玩家后 `setDead` + `removeEntity`；模板/快照/玩家状态按服务器存于 `IdentityHashMap`，`ServerStoppedEvent` 清理。
17. **服务端寻路导航**：`Navigation` 在脚下方块格上做 4 方向 A*（可站立 = 脚+头两格无完整碰撞箱且非流体/火/岩浆/仙人掌 + 下方完整碰撞方块 `maxY ≥ 1` 且高度 `≥ 1`；平地代价 1、跳上 1 格代价 2、下落 1-3 格代价 1+0.5×落差；上限 8000 次扩展与 ±6 高度窗口）；每 tick 在 `keys.preTick()` 之后、`onUpdateEntity()` 之前由 `tickNavigation` 覆盖 `rotationYaw/rotationYawHead/renderYawOffset = yaw` 并写 `moveForward = 1`，需要上台阶/卡住时直接调用 `player.jump()`（10 tick 冷却）；路径点到达判定为水平 0.35 半径内且 |dy|≤0.85；卡住 80 tick / 超时 / 无路径则失败；`follow` 每 10 tick 重新规划（`nearest` 归一化为 `@e[type=!minecraft:player,limit=1]`），`collect` 在 1.15 格内原地等待拾取（40 tick 超时），掉落物搜索使用 `getEntityBoundingBox().grow(radius, radius, radius)`；`stop` 取消导航并回调 CANCELLED，玩家移除/停服静默取消（`cancelSilently`）。

---

## 与 1.21.1 版本的差异 / 1.12.2 特有事项

- **tick 时间控制用 Forge coremod（ASM 字节码转换）而不是 Mixin**：无 Mixin 依赖，改写的是 `MinecraftServer.run()` 的睡眠时长与 `updateTimeLightAndEntities` 头部；调整 `rate`/`sprint` 会影响全服 tick 节奏（脚本与命令仍推进）。
- **`assert blocktag` 不可用**：1.12.2 没有方块标签系统，调用时返回明确失败 `block tags are not available in Minecraft 1.12.2`；请用 `assert blockstate` / `assert block` 替代。
- **没有 bossbar 数据包**：`assert bossbar` 返回 `bossbar packets are not available in Minecraft 1.12.2`，`lastbossbar`/`bossbar` capture 无实际内容。
- **客户端包语义差异**：1.12.2 `/playsound` 发送 `SPacketCustomSound`（记录为 `sound <soundName>`）；`screen` 来自 `SPacketOpenWindow` 的 `inventoryType`（如 `minecraft:chest`，1.21.1 则是 `minecraft:generic_9x3`）；`title` 文本是 JSON 组件（`/title <player> title {"text":"..."}`）。
- **`assert blockstate` 已支持**：通过 1.12.2 的 `IProperty` 校验（如 `assert blockstate 12 100 12 facing=east half=bottom`、`age=1`）；`/setblock` 也支持 `facing=east,half=bottom` 属性写法。
- **物品与方块 id 差异**：物品 NBT 为 1.12.2 格式 `{Item:{id:"minecraft:diamond",Count:3b},PickupDelay:32767s}`；甘蔗 id 是 `minecraft:reeds`，且 `randomTick` 需要相邻水才能存活，`trigger randomtick` 测试前要先放水。
- **没有 `/data` 与 `/execute` 命令**：方块 NBT 用动作 `blockdata merge`，容器槽位用 `containerset`，读取/断言用 `capture block/container` 与框架断言。
- **半径检索与 AABB 同步**：1.12.2 的 `AxisAlignedBB.expand` 只向正方向扩展，框架内部统一用 `grow`；`setPositionAndRotation`/`setPositionAndUpdate` 不会更新 `boundingBox`，框架在生成/传送/恢复玩家状态后补 `setPosition` 同步。
- **事件日志类型**：1.12.2 支持 `join/leave/respawn/dimension/hurt/death/block_break/block_place/use_block/use_item/interact_entity/interact_entity_at/attack_entity/pickup/container_open/container_close/chat/advancement/sleep`（没有 1.21.1 的 `trade`）。
- **`/efp spawn` 命令不支持 `facing/in`**：这两个选项仅在脚本 `spawn` 语句中解析。
- **RCON 等非主线程**：RCON 触发的 `/efp run` / `/efp <action>` 会自动 `addScheduledTask` 切回服务器主线程执行（回执为 `queued action on server thread`，实际结果随后以聊天消息回传）；`/efp script run` 始终在主线程 tick 中执行。
- **客户端渲染/视觉比较/OBJ 导出**：代码已实现并编译，但本环境未做运行时验证（见"远程渲染闭环"）。
- **不支持的扩展动作**：`recipe`（1.12.2 无 `CPacketPlaceRecipe`）与 `pickitem`（1.12.2 无中键选取包）调用时返回明确的失败信息。
- **`openmenu crafting`** 会临时放置工作台方块并在关闭后恢复；`openblock <pos>` 是对已有方块的真实右键。
- **`cap:`** 在 1.12.2 没有 Capability/Attachment 枚举：先按插件 capture 前缀匹配，再作为实体持久化数据键（ForgeData）读取。
- **没有 `/tag` 命令**：脚本选择器支持 `tag=`（读取实体 `getTags()`），但给实体打标签要用 `/scoreboard players tag <entity> add <tag>` 或 summon NBT 的 `Tags:["tag"]`；筛选假玩家用 `name=<name>`。
- **`marker`/`display` 实体与 1.20+ 数据包**在 1.12.2 不存在；`damage` 命令也不存在（测试里用 `attack`/`kill`/`effect`）。
- **dev 与生产差异**：所有数据包构造/读取走 `Packets` 反射（MCP 优先、SRG 回退）；`GameType`/`CooldownTracker` 等也做了生产环境适配。
- **无内置修真模组联动插件**：通过测试扩展 SPI 自行实现（见"测试扩展 SPI"）。
- **`spawn` 语法**：脚本中为 `spawn <name> [at x y z] [facing yaw [pitch]] [in <gamemode|dimension>]`；命令中为 `/efp spawn <name> [x y z]`（无 `at` 关键字）。
- **`capture` 的 `selector`**：`e:@e[...]`/`e:@p[...]`/`e:@a[...]`，只支持 `tag/type/name/limit/r|distance/sort` 参数（`type` 支持 `!` 取反）。

---

## 已知限制

- 客户端渲染导出/比较与自动连接流程必须在真实 1.12.2 客户端中执行；当前只验证了编译，服务器无头环境只能做 dump 与脚本断言。
- 离线服务器下假玩家使用默认皮肤（离线 profile 无纹理属性）。
- `chat` 走服务端 `PlayerList#sendMessage` 广播路径（会先发布 `ServerChatEvent`）。
- `/efp cmd` 使用假玩家自己的权限执行命令；需要 OP 时先 `/efp op <name> true`（会写入 `ops.json`）。
- 载具：`ride` 走真实实体交互包；`vehiclemove` 是载具移动包驱动的瞬移式同步，`paddle` 只发划桨动画包，不模拟完整客户端船物理（浮力/转向/碰撞减速）。
- `assert render` 依赖在线客户端和已记录的基线；`examples/` 中未包含视觉示例脚本（1.12.2 客户端未验证）。
- 脚本 `cleanup blocks` 上限 32768 格；`fixture platform/arena` 只操作假人所在区块已加载的方块。
- 导航寻路假设整格碰撞地形：水/岩浆/火/仙人掌视为不可通行，不识别台阶/楼梯/门/栅栏门/梯子/船等非整格通行方式（卡住 80 tick 后失败）；同一假人同时只能有一个导航任务（再次 `goto/follow/collect` 需先 `stop` 或等待结束）；导航期间每 tick 覆盖 `moveForward/yaw`，会与本脚本或 fork 分支的 `key` 移动输入冲突；`collect` 对仍有 pickup delay 的掉落物等待 40 tick 后失败。
- `fixture save/paste` 模板、`snapshot` 快照与 `fixture playerstate` 状态仅存在内存（按服务器实例隔离，重启清空），单次区域上限 262144 格（64³）；快照比较使用 TileEntity 完整 NBT，仍在变化的容器/漏斗等会体现为差异。
- `fixture playerstate restore` 通过 `readFromNBT` 恢复玩家 NBT 并显式补上游戏模式（原版只在登录流程中读取 `playerGameType`）；不恢复客户端侧正在打开的菜单，也不会重置能力/冷却缓存。
- `trigger randomtick` 直接调用一次 `Block.randomTick`（不读取 `randomTickSpeed` 规则）；`trigger blockevent` 需在下一 tick 方块事件被世界处理且该格仍是原方块；`trigger tiletick` 只调度方块计划刻；`trigger removeentity` 直接 `setDead/removeEntity`，不触发死亡/掉落流程。
- tick 时间控制依赖 coremod 对 `MinecraftServer` 内部方法名（`updateTimeLightAndEntities`/`func_71190_q`、`run`）与 `Thread.sleep(50L)` 结构的匹配；若更换 Forge/反编译映射导致字节码结构变化，需要同步调整 `MinecraftServerTransformer`（当前已验证生产 reobf jar 与 dev 环境）。
- 1.12.2 脚本物品 NBT 使用旧格式：`{Item:{id:"minecraft:diamond",Count:3b},PickupDelay:32767s}`（`Count` 为 byte，`tag` 字段为物品 NBT）；没有 `/item replace` 命令，使用框架动作 `containerset <x y z> <slot> <item> [count]`。
- `blocktag`、`bossbar` 断言在 1.12.2 明确不支持；`assert blockstate` 仅支持 1.12.2 方块属性。

---

## 目录结构

```
1.12.2exfakeplayer/
├─ build.gradle / gradle.properties / settings.gradle   ForgeGradle 3.0.197 + Gradle 4.9 wrapper
├─ local-repo/                        离线 Maven 仓库（MC 1.12.2 下架依赖与 client pom）
├─ src/main/java/com/lisheng/exfakeplayer/
│  ├─ ExFakePlayerMod.java            主类（命令/tick/生命周期/TickControl 接入）
│  ├─ api/                            公共 API（spawn/remove/get/list/runScript/ActionResult/FakeKey/事件）
│  │  └─ test/                        测试扩展 SPI（ExFakePlayerTestPlugin/TestExtensions/TestContext/事件）
│  ├─ asm/                            Forge coremod（ExFakePlayerCorePlugin + MinecraftServerTransformer）
│  ├─ command/CommandEfp.java         /efp 命令树（1.12.2 扁平子命令，含 tick/events/trigger/snapshot/stop）
│  ├─ network/NetworkHandler.java     SimpleNetworkWrapper 通道（render/compare 消息）
│  ├─ server/
│  │  ├─ FakePlayerManager            注册表与 spawn/remove
│  │  ├─ FakePlayerController         玩家门面（tick/调度/历史/snapshot）
│  │  ├─ SimulatedNetworkManager      模拟客户端连接（Clientbound 捕获/传送 ack/故障注入/包语义记录）
│  │  ├─ RenderRequests               服务端 → 客户端渲染/比较请求表
│  │  ├─ tick/TickControl             tick 状态机与 ASM 注入入口（freeze/step/rate/sprint/stop/status）
│  │  ├─ event/                       EventLog + ServerEventLogger（Forge 事件监听）
│  │  ├─ action/                      按键(ActionPack)/动作/挖掘/GUI/载具/夹具/调度器/随机/Packets 反射工厂/
│  │  │                               SelectorUtil/RegionTemplates/WorldTriggers/Navigation
│  │  ├─ dump/DumpService             NBT/背包/持久化数据/内存 dump
│  │  ├─ plugin/PluginManager         测试插件注册表（ServiceLoader + Forge 事件）
│  │  └─ script/                      DSL 解析(AST/跳转/include/fork)/执行/管理 + SnapshotStore 区域快照
│  └─ client/                         客户端自动连接、离屏视图、视觉比较、OBJ 导出（未运行时验证）
├─ examples/                          smoke112 / full112 / lang112 / skip112 回归脚本 + features/（P0+P1 特性脚本）
├─ _test/                             rcon.cjs / run_suite.cjs / run_regression.sh / run_feature_pack.sh
└─ server/                            专用 1.12.2 Forge 测试服务端（配置 + mods + 世界）
```
