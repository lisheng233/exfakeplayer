# Ex Fake Player 功能拓展调研：同类模组与测试框架能借鉴什么

> 调研日期：2026-12-21 · 主要针对 26.3 Fabric 版（多数能力可反向移植到 1.20.1 / 1.21.1 / 1.12.2）
>
> 定位回顾：Ex Fake Player 的核心优势是 **“真实 `ServerPlayer` + 真实数据包处理链”**（对被测模组而言与真人玩家无异），面向 **模组开发者** 的服务端/客户端自动化测试。因此拓展方向应优先强化“可测、可断言、可复现、可快进、可观测”，而不是 Carpet 那种“生存服玩法/挂机工具”。

---

## 1. 调研对象一览

| 项目 | 类型 / 定位 | 值得关注的部分 |
| --- | --- | --- |
| **Carpet (fabric-carpet)** | Fabric 技术向模组，假人 `/player` 的鼻祖 | `/player` 动作包（ActionPack）、`/tick`、`/log`、`/info`、`/draw`、`/distance`、`/counter`、Scarpet 脚本 |
| **Carpet TIS Addition** | Carpet 扩展（26.x 仍在更新） | `/manipulate`（确定性触发 randomTick / tileTick / blockEvent / 更新发射 / 区块操作）、`/raycast`、`/lifetime` 实体生命周期追踪、`/possession` 真人接管假人身体、`/removeentity`、`/refresh`、`/speedtest`、`/sleep`（制造卡顿）、`fakePlayerTicksLikeRealPlayer`、`fakePlayerNamePrefix/Suffix`、`commandPlayerActionPerTick` |
| **Carpet 其它扩展**（GCA / Carpet PVP / 假人扩展类） | 围绕 Carpet 的假人增强 | GCA：`openFakePlayerInventory`、`fakePlayerAutoFish`、`fakePlayerAutoReplenishment`、假人名称后缀、`commandBot`；Carpet PVP：`itemCd` 重置冷却、空挥（不攻击的 swing）、`look upon <entity> [eyes|feet|closest]`、玩家命令支持目标选择器、`/playerspawn ... at ... in <gamemode> on <dim>` |
| **原版 GameTest 框架（1.21.5+ 重写，26.3 内置 `/test`）** | Mojang 官方游戏内测试 | `GameTestHelper` 60+ 断言/操作助手、`GameTestSequence`（`thenWaitUntil` / `thenExecuteAfter` / `thenIdle` / `thenSucceed`）、`succeedWhen*` 轮询、`makeMockServerPlayerInLevel` 模拟玩家、`/test run|runall|runmultiple|runfailed|verify|stop`、重试/多次验证、JUnit 风格报告、测试服务端自动退出 |
| **Fabric / NeoForge gametest + Fabric Loader JUnit** | 模组加载器测试设施 | `fabric-gametest-api-v1`（`@GameTest`）、`fabric-client-gametest-api-v1`（客户端测试）、`fabric-loader-junit`（单元测试）；NeoForge `GameTestPlayer`（`makeTickingMockServerPlayerInLevel`、`moveToCentre`） |
| **Mineflayer + 插件生态** | 协议层外部机器人（Node.js） | 完整客户端物理/背包/合成/容器/Furnace/附魔/村民/钓鱼/战斗；插件：`pathfinder`（A* + Goal 系统）、`collectblock`、`pvp`、`tool`、`armor-manager`、`auto-eat`、`blockfinder`、`scaffold`、`statemachine`、`prismarine-viewer`、`web-inventory`、`dashboard` |
| **HeadlessMC** | 命令行无头启动器 + CI 测试工具 | 无头启动客户端/服务端、QuickPlay 直连、JSON 步骤式命令测试（`SEND` 命令 → `ENDSWITH`/`CONTAINS` 校验输出、超时）、CI 流水线集成 |
| **各类“假人”模组/插件**（假人伙伴、fakeplayer 插件、UltiBot、minecraft-fakeplayer 等） | 服务器假人管理 / 挂机 / 工作型 AI | 假人背包界面、附身（视角切到假人）、潜影盒一键换装、自动补货、自动钓鱼、按玩家名同步皮肤、跟随/守卫/矿工/伐木/农夫/信使/工匠等 AI 任务、个人配置（`/fp set/config`）、权限节点体系 |

---

## 2. 现状对照（Ex Fake Player 26.3 已有 vs 同类可借鉴）

图例：✅ 已有 · 🟡 部分具备 · ⭕ 缺失

| 主题 | 我们的现状 | 同类参考 → 可补的能力 |
| --- | --- | --- |
| 真实假人登录/持久化/多假人 | ✅ `PlayerList#placeNewPlayer` + playerdata 加载，任意数量 | — |
| 基础操作 | ✅ key tap/press/hold/down/up、look/lookat/move、mine、use/useair/useon、attack/interact/interactat、swing、slot/drop/swap、chat/cmd | 🟡 `drop` 只有 `all`；缺 `drop mainhand/offhand/<slot>`（Carpet）；缺 `stop`（一键停掉所有输入/持续动作/调度任务）；缺 `wakeUp`（叫醒）；`spawn` 缺 `facing / in <dim> / in <gamemode>`（Carpet） |
| 持续/周期动作 | 🟡 `key hold <move> <ticks>` 能按住移动键 | ⭕ Carpet 的 **ActionPack**：`use/attack/jump/drop continuous|interval <ticks>`，可长期周期执行直到 `stop`；TIS `perTick` 动作模式 |
| 多假人协同 | 🟡 可生成多个假人，但脚本是串行语句 | ⭕ 组（group/tag）控制、`parallel { ... }` / `fork/join` 并发、对组广播动作（Carpet 假人扩展类的组控制/队形思路） |
| 脚本控制流 | 🟡 `set/calc/loop/wait/waituntil/require/stop` | ⭕ `if/elif/else`、`while`、`break/continue`、`include`/子脚本、`retry`、`timeout` 包装 |
| GUI 自动化 | ✅ 非常完整（click 全模式、drag、recipe、button/rename/editbook/sign/beacon/trade…） | 🟡 可补：假人背包被真人打开（GCA `openFakePlayerInventory`）、批量槽位操作辅助（按物品名/标签整理背包） |
| 创造/物品 | ✅ creativegive/creativeset + SNBT | 🟡 缺“装备预设”（一键整套护甲/工具，SNBT 模板）与“自动补货”（GCA，低优先） |
| 载具 | ✅ ride/dismount/vehiclemove/paddle | — |
| 死亡/重生 | ✅ kill/respawn | 🟡 `wakeUp`、睡眠/起床测试 |
| Tick/时间控制 | ⭕ 只有真实时间 `wait <ticks>`（20 tick/s） | ⭕ Carpet `/tick freeze|step|rate|warp` + TIS；原版 26.3 `/tick` 已有 `freeze/step/sprint/rate/query`。**测试提速与逐 tick 精确断言**的关键缺口 |
| 寻路/移动 | 🟡 `move` 是直接传送，`key hold forward` 是直线走 | ⭕ Mineflayer pathfinder（A* + Goal）、Carpet `move forward/backward/left/right` 持续移动；`goto`、`follow`、`collect`（走到掉落物拾取）、`lookat entity [eyes|feet|closest]`（Carpet PVP）、`raycast`（TIS） |
| 世界/实体观测与断言 | ✅ var/block/blocknbt/container/entity(health/effect/exists)/player 字段/chat/cap/pd/state/dump | ⭕ GameTest 风格断言库：实体数量（范围内）、item entity 数量、`assert containercontains/empty`、方块 state 属性、redstone 信号、实体手持/装备/携带物品、实体 NBT 路径（`capture e:... nbt:`）、属性/进度/统计/计分板、`assert same blockstates`、`capture inv` 完整背包快照 |
| 事件观测 | 🟡 只有 chat 捕获 + 轮询式 `waituntil` | ⭕ Fabric 服务端事件钩子（受伤/死亡/拾取/方块破坏放置/交易/进服离服/进度/容器开关…）→ 事件日志 + `waituntil event` / `assert event` / `capture event` |
| 客户端→服务端反馈验证 | 🟡 模拟客户端捕获了聊天/开屏/手持槽等少数包，`dump full` 里有 `packetTypes` 直方图 | ⭕ 包级断言：`assert packet <type>`、`capture pkt / title / subtitle / actionbar / toast / bossbar / sound / particle`——**无需真实客户端**即可验证服务端发出的 UI/音效/粒子反馈（同类几乎都没有） |
| 确定性触发/调试 | ✅ `random seed/next`、`net delay/reorder`、`cooldown clear`、`blockdata merge`、`fixture`、`cleanup` | ⭕ TIS `/manipulate` 风格：立即触发 `random_tick` / `tile_tick` / `block_event` / `precipitation_tick`、发射 block/state/light 更新、实体速度/列表乱序、`removeentity` |
| 场景隔离/夹具 | 🟡 `fixture arena/platform/player/playerdata`、`cleanup` | ⭕ 模板化：`fixture save <name> <pos1> <pos2>` / `fixture paste <name>`（含方块实体）、barrier 边界盒、玩家状态快照/恢复（背包/效果/位置/模式一键还原）、`fixture clearitems`、结构与原版 `.nbt` 结构文件互操作（GameTest 的 structure template 思路） |
| 渲染/视觉/OBJ | ✅ 五视图 PNG、`assert render` 基线对比、OBJ+MTL+皮肤、客户端自动连接/自动测试 | 🟡 可补：全场景（HUD+世界）截图对比、客户端 UI 状态断言（当前 Screen 类型、标题/toast 捕获）、`/efpclient exec <cmd>` 让真实客户端发命令/交互（client gametest 方向） |
| 录制/回放 | ⭕ | ⭕ ReplayMod/Carpet `shadow` 思路：录制真实玩家（或脚本操作）为可重放 `.exfp`/JSON；确定性 fuzz（固定种子随机动作序列，失败时保存可重放日志） |
| 性能度量 | 🟡 `dump mem`、`dump history`（每动作耗时 tick/ms） | ⭕ Carpet `/tick health`、TIS `/lifetime`、`/tps` 思路：`measure start/stop` 采集 MSPT/TPS/内存/实体数/区块数，输出 JSON 并可 `assert mspt < x` |
| 跨维度 | ⭕ 假人只在 spawn 的维度 | ⭕ `spawn ... in <dim>`、`bot dimension <dim>`、传送门测试助手（放门→等待维度变化） |
| 假人外观/身份 | 🟡 离线 UUID，离线服默认皮肤 | ⭕ `skin <bot> <playerName|url|default>`（视觉基线更可控）、名称前后缀规则（TIS/GCA）、`fakePlayerNoScoreboardCounter` 等 |
| 测试编排/CI | ✅ `.exfp` DSL、JSON + JUnit XML、suite runner、SPI 插件、`run_regression.sh` | 🟡 可补：脚本标签/过滤、`--repeat N` / `--verify`（多次重跑找偶发失败）、失败重试、HTML 报告、并行套件（不同区域隔离）、与 Fabric/NeoForge GameTest 互通（`@GameTest` 适配器或 `/test` 桥接） |
| 手动调试体验 | 🟡 命令 + dump + renders | ⭕ TIS `/possession attach`：真人客户端接管假人身体（手动复现问题极方便，但实现较重，列为远期） |

---

## 3. 推荐路线图（按“模组开发测试价值 / 实现成本”排序）

### P0 — 高收益、直接提升测试表达力与速度

1. **Tick 时间控制（快进/定格/逐 tick）**
   - 参考：Carpet `/tick warp`、TIS `/tick warp status`、原版 26.3 `/tick freeze|step|sprint|rate|query`。
   - 脚本语法草案：`tick freeze` / `tick unfreeze` / `tick step <n>` / `tick rate <tps>` / `tick sprint` / `tick stop`；以及 `wait <ticks> fast`（或 `warp <ticks>`：以 sprint 尽快跑完指定 tick，逻辑仍逐 tick 20 TPS 语义）。
   - 价值：药水/BOSS 计时/作物生长/冷却测试从“真等几分钟”变成“几秒”；冻结后 `tick step 1` + 逐 tick 断言可以做精确时序测试。
   - 成本：低（包装服务端 `TickRateManager`/vanilla `/tick` 命令 + 脚本状态恢复）。

2. **动作包补齐（Carpet ActionPack 思路）**
   - `key use|attack|jump continuous` / `key use|attack interval <ticks>`（现有 `key hold` 扩展为通用持续动作，注册为可取消任务）；
   - `stop`（停全部持续动作/按键/当前挖掘/调度任务）；`drop mainhand|offhand|all|<slot>`；`jump`；`wakeUp`；
   - `spawn <name> at <x y z> [facing <yaw> <pitch>] [in <dimension>] [in <gamemode>]`。
   - 成本：低-中。

3. **脚本控制流 + 多假人并发**
   - `if <cond> { } elif ... else { }`、`while <cond> { }`、`break`/`continue`、`call <file>`/`include`；
   - `parallel { ... }` / `fork <label> { ... }` / `join <label>`（块内语句按 tick 级并发推进，各自动作独立调度）；`group`（`group create team1 a b c` + `group team1 <action>`）。
   - 价值：多玩家场景（交易/战斗/推挤/同步开箱）与条件化测试脚本。
   - 成本：中（需要把 `ScriptRunner` 的单指针执行器改成可嵌套/并发的步进状态机）。

4. **事件钩子 + 包级断言（核心差异化）**
   - 事件日志：通过 Fabric API 事件（`ServerLivingEntityEvents.AFTER_DEATH`、`ServerEntityEvents`、`PlayerBlockBreakEvents`、`UseBlockCallback`/`UseItemCallback`、`ServerMessageEvents`、`ServerPlayConnectionEvents`、`ServerPlayerEvents` 等）记录最近 N 条事件（类型/时间/实体/位置/数据），脚本可 `waituntil event ...`、`assert event ... count <op> <n>`、`capture ev ...`、`clearevents`。
   - 包级断言：模拟客户端已按类型分发 Clientbound 包，开放 `capture pkt <packetId|class>`、`assert packet <packetId> [within <ticks>]`、语义化 `capture title|subtitle|actionbar|toast|bossbar|sound|particles`（解析已收包）。
   - 价值：验证“模组给玩家的反馈/事件回调是否触发、是否只触发一次”，很多客户端可见效果无需真实客户端即可测；事件断言比轮询更精确（不遗漏瞬时事件）。
   - 成本：中。

### P1 — 断言/观测库与场景夹具（对齐 GameTest 助手）

5. **断言库扩充（GameTest parity）**
   - `assert entity count <selector> <op> <n> [within <r>|box ...]`、`assert entity notexists`（已有）、`assert entity <sel> holding <item>`、`assert entity <sel> inventory <item>`、`assert entity <sel> nbt <path> [op] <value>`、`assert entity <sel> touching <x y z>`；
   - `assert item <itemId> count <op> <n> near <x y z> r`（掉落物数量/不存在，GameTest `assertItemEntityCountIs`）；
   - `assert container empty`、`assert containercontains <pos> <item> [count]`、`assert blockstate <pos> prop=value ...`、`assert blocktag <pos> <tag>`、`assert redstone <pos> <dir> <op> <power>`；
   - 玩家：`assert effect <id> [amp]`、`assert attribute <attr> <op> <v>`、`assert advancement <id>`、`assert score <obj> <op> <n>`；`capture inv`（背包 JSON 快照）、`capture attr`、`capture score`、`capture e:<sel> nbt <path>`；
   - `snapshot save <name>` / `assert snapshot <name> same|diff <n>`（区域方块 + 方块实体对比）。
   - 成本：低-中（大部分是已有 `capture`/`dump` 能力的语法糖）。

6. **场景夹具增强 + 确定性触发（TIS `/manipulate` 思路）**
   - `fixture save <name> <x1 y1 z1> <x2 y2 z2>` / `fixture paste <name> [at x y z]`（方块+方块实体；可与原版 structure 文件互通）、`fixture box ...`（barrier 包边）、`fixture clearitems [r]`、`fixture playerstate save|restore <name>`；
   - `trigger randomtick <pos> [n]`、`trigger tiletick <pos> <block> [delay]`、`trigger blockevent <pos> <block> <type> <data>`、`trigger update <pos> [block|state|light]`；`removeentity <selector>`；
   - 价值：红石/农场/随机刻相关模组可以“立即触发一次随机刻/计划刻/方块事件”做精确验证。
   - 成本：中。

7. **导航能力（Mineflayer pathfinder / Carpet move 思路）**
   - `goto <x> <y> <z> [tol] [timeout <ticks>]`（A*：走/跳 1 格/下落/游泳/爬梯，逐 tick 写输入键走真实物理）、`follow <selector> [distance]`、`stop`；
   - `collect <itemId|nearest> [radius]`（走到掉落物 1.5 格内等待拾取）；`lookat entity <selector> [eyes|feet|closest]`；`raycast <from> <to> [shape] [fluid]`；
   - 价值：触发压力板/绊线/传送门/掉落物拾取/跟随与逃跑 AI 测试。
   - 成本：中-高（寻路本身）。

### P2 — 差异化进阶

8. **录制 / 回放 / Fuzz**：`record start <bot> <file>` 记录真实动作流生成 `.exfp`/JSON；`replay <file>`；`fuzz <actions> seed <n>` 生成确定性随机动作序列并保存可重放日志。
9. **性能度量**：`measure start <label>` / `measure stop` / `assert mspt < x`，输出 MSPT/TPS/内存/实体数/区块数报告；`dump` 扩展。
10. **跨维度与传送门**：`spawn ... in <dim>`、`bot dimension <dim>`、`portal wait`（放置/进入门 → 断言维度切换与坐标换算）。
11. **客户端测试增强**：全场景截图对比（HUD+世界）、客户端 UI 状态断言（当前 Screen、标题/toast/音效捕获）、`/efpclient exec` 驱动真实客户端交互；与 `fabric-client-gametest-api-v1` 协作。
12. **测试编排**：脚本标签/过滤、`--repeat N` / `--verify`、失败重试、HTML 报告、并行隔离套件；可选 `@GameTest` 桥接。
13. **假人体验/身份**：`skin <bot> <playerName|url|default>`、名称前后缀、`distance`/`info entity` 等调试命令；远期可选 `/possession` 式真人接管假人（手动调试用）。

### 不建议照搬（定位不同）

- Scarpet 式完整脚本语言（已有 `.exfp` DSL + Java SPI 插件，可加 `include`/函数即可）；
- Carpet 的玩法规则（`carpet.conf` 规则开关）；
- 工作型假人 AI（矿工/伐木/农夫/守卫/信使——那是生存服/整合包需求，不是模组测试需求）；
- 假人伙伴式附身 + 背包 GUI 的完整体验（可留作远期可选项）。

---

## 4. 如果只做一批：建议的第一批（P0 全部）

1. Tick 控制语句（`tick freeze/step/rate/sprint` + `wait <n> fast`）
2. ActionPack 补齐（`use/attack interval|continuous`、`stop`、`drop` 细粒度、`spawn` 选项）
3. 脚本控制流（`if/while/break/continue/include`）+ `parallel`/`fork-join` 多假人并发
4. 事件日志（服务端事件钩子）+ 包级/语义化断言（`assert packet`、`capture title/sound/bossbar/...`）

理由：这四项直接补齐与 Carpet/TIS/GameTest 差距最大的“快进、持续动作、并发、事件观测”，且全部是模组开发测试的刚需；每项都能独立落地并沿用现有脚本/结果格式（JSON + JUnit XML）。

---

## 5. 主要参考来源

- Carpet `PlayerCommand` 源码（`/player` 全部子命令）：https://github.com/gnembon/fabric-carpet/blob/master/src/main/java/carpet/commands/PlayerCommand.java
- Carpet README / `/tick warp`：https://github.com/gnembon/fabric-carpet
- Carpet 指令介绍（MC百科）：https://www.mcmod.cn/class/2361.html
- Carpet TIS Addition 官方文档（命令）：https://carpet.tis.world/docs/commands
- Carpet TIS Addition 规则（`fakePlayerNamePrefix/Suffix`、`fakePlayerTicksLikeRealPlayer`、`commandPlayerActionPerTick` 等）：https://carpet.tis.world/docs/rules
- Carpet TIS Addition（MC百科）：https://www.mcmod.cn/class/5664.html
- Gugle's Carpet Addition（`openFakePlayerInventory`、`fakePlayerAutoFish` 等）：https://www.mclists.cn/mod/UHjbX5mk/guglecarpetaddition.html
- Carpet PVP Mod（`itemCd`、`look upon`、目标选择器）：https://www.9minecraft.net/carpet-pvp-mod/
- Minecraft 26.3 原版 `GameTestHelper` / `GameTestSequence` / `TestCommand` 源码（本机反编译 `.gradle/loom-cache` 的 26.3 common jar）
- Fabric 自动化测试文档：https://docs.fabricmc.net/zh_cn/1.21.11/develop/automatic-testing
- NeoForge 测试框架（`GameTestPlayer`）：https://m.blog.csdn.net/gitblog_00088/article/details/153383608
- Mineflayer（README/插件）：https://gitmemories.com/PrismarineJS/mineflayer
- HeadlessMC：https://deepwiki.com/headlesshq/headlessmc/1-overview ；https://github.com/headlesshq/headlessmc/blob/main/README.md
- 假人伙伴（MC百科）：https://www.mcmod.cn/class/27980.html
- minecraft-fakeplayer（`/fp` 命令集）：https://github.com/tanyaofei/minecraft-fakeplayer/blob/master/README.md
- UltiBot（假人动作枚举）：https://github.com/UltiKits/UltiBot
