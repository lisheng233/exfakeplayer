[English](README.md) | **简体中文**

# Ex Fake Player

**面向 Minecraft 26.3 / Fabric 开发环境（`runServer`）的真实假玩家测试框架。**

包名：`com.lisheng.exfakeplayer` · Mod ID：`exfakeplayer` · 版本：`26.3-0.1.0` · Fabric Loader `0.19.5` · Fabric API `0.161.0+26.3` · Loom `1.17.21` · Java 25

每个虚拟玩家都是一个**真实的 `ServerPlayer`**：通过 `PlayerList#placeNewPlayer` 完成登录（并按原版登录流程加载 playerdata），配合真实的 `ServerGamePacketListenerImpl` 与自定义 `SimulatedClient`，进入服务端玩家列表、触发登录/登出流程、拥有 playerdata 与统计持久化，对其它模组而言与真人玩家无异。所有操作都经由真实的数据包处理链（`ServerGamePacketListenerImpl#handle*`）执行。

---

## 功能总览

| 需求 | 实现 |
| --- | --- |
| 真实 player（一个或多个） | 真实 `ServerPlayer` + `ServerGamePacketListenerImpl` + 模拟连接；`/efp spawn` 可生成任意数量；登录前按 `PrepareSpawnTask` 同样的方式 `loadPlayerData` + `player.load(TagValueInput)`，重连/重登保留背包等 playerdata |
| 模拟人类按键（时长/次数/间隔） | `key tap/press/hold/down/up`；移动键写入 `xxa/zza/jumping` 驱动服务端物理，动作键走真实数据包；潜行/疾跑用 `ServerboundPlayerInputPacket(Input)` 上报（26.3 已无 PRESS/RELEASE_SHIFT_KEY） |
| 模拟 GUI 操作（原版） | `ServerboundContainerClickPacket`（26.3 `ContainerInput` + `HashedStack`）→ `AbstractContainerMenu#clicked`：left/right/shift/throw/throw_all/pickupall(clone)/offhand/swap:N/double/`find:<item>`/`-999`（界面外点击）、QUICK_CRAFT 拖拽；另有按钮/重命名/成书/告示牌/信标/交易；`recipe` 通过 `RecipeManager#listDisplaysForRecipe` 反查 `RecipeDisplayId` → `ServerboundPlaceRecipePacket` |
| 创造模式物品栏 | `ServerboundSetCreativeModeSlotPacket`：`creativegive` / `creativeset`（槽位 1-45，支持 SNBT） |
| 载具交互 | `ride`（`ServerboundInteractPacket(entityId, hand, location, shift)`）、`dismount`（`ServerboundPlayerInputPacket` 潜行）、`vehiclemove`（`ServerboundMoveVehiclePacket.fromEntity`）、`paddle`（`ServerboundPaddleBoatPacket`） |
| 完整破坏方块流程 | `ServerboundPlayerActionPacket` START → 本地按 `getDestroyProgress` 累积进度 → STOP/ABORT（`handlePlayerAction` 真实路径） |
| 方块/实体交互 | `useon`（`ServerboundUseItemOnPacket`）、`use`/`useair`（`ServerboundUseItemPacket`）、`attack`（26.3 `ServerboundAttackPacket`）、`interact`/`interactat`（`ServerboundInteractPacket` 携带相对命中点）、`swing`（`ServerboundPunchPacket.INSTANCE`） |
| 死亡重生 | `kill` → `respawn`（`ServerboundClientCommandPacket.PERFORM_RESPAWN` → `PlayerList#respawn`，控制器跟随 `connection.player` 重新绑定新实体） |
| 渲染请求通道 | 服务端 `render` / `assert render` → Fabric `CustomPacketPayload` 通道 `exfakeplayer` → 在线客户端；客户端用 26.3 管线离屏渲染（`EntityRenderDispatcher#extractEntity/submit` → `SubmitNodeStorage` → `FeatureRenderDispatcher#prepareFrame/renderAllFeatures` 在自定义 `RenderPass` 中绘制 → `copyTextureToBuffer` 异步回读），输出五视图 PNG 或 OBJ+MTL+皮肤并回传结果（服务端 400 tick 超时） |
| dump 完整状态（含内存） | `/efp dump <name> full/nbt/cap/mem/state/history`，JSON（+SNBT）；`cap` 反射枚举 Fabric Data Attachment 注册表 |
| 脚本 | 行式 DSL（`<serverDir>/exfakeplayer/scripts/*.exfp`），`/efp script run`，变量/循环/等待/断言/capture/服务器命令 |
| 故障注入与确定性随机 | `net delay/reorder/clear/status`（模拟客户端出站包延迟/抖动/同 tick 乱序）、`random seed/next`（反射改写 `level.getRandom()` 的 `AtomicLong` LCG 状态） |
| 测试扩展 SPI | `ExFakePlayerTestPlugin`：`ExFakePlayerTestPluginEvent.registerListener(...)` 或 ServiceLoader；动作/断言/capture 前缀/夹具 |

---

## 构建与运行

要求：**JDK 25**（Gradle toolchain 声明，路径登记在 `gradle.properties`）、Gradle 9.5.1（自带 wrapper）、Fabric Loom `1.17.21`、Fabric Loader `0.19.5`、Fabric API `0.161.0+26.3`、Minecraft `26.3`（官方类名未混淆，无 mappings 声明）。

```bash
cd 26.3exfakeplayer

# 构建（依赖均已在本机 Gradle 缓存，可离线构建）
./gradlew --offline build
# 产物: build/libs/exfakeplayer-26.3-0.1.0.jar（fabric.mod.json 版本号展开为 26.3-0.1.0）

# 开发/测试服务端（工作目录 run/）与客户端（工作目录 runClient/）
./gradlew --offline runServer
./gradlew --offline runClient
```

说明：

- `splitEnvironmentSourceSets()`：服务端逻辑在 `src/main/java`，客户端（命令、自动连接、网络接收器）在 `src/client/java`，专用服务端不会加载客户端类。
- `run/` 目录已配好可直接使用的测试服务端：`eula.txt`、`server.properties`（端口 25565，`enable-rcon=true`、`rcon.port=25590`、`rcon.password=efptest`、`online-mode=false`、`enforce-secure-profile=false`、`white-list=false`、`max-players=16`、`max-tick-time=-1`）、`config/`（yvanchuxiuzhen 配置）、`mods/yvanchuxiuzhen-0.1.0.jar`（复制自 `D:\programs\coding\yvanchu26.3\yvanchuxiuzhen\build\libs`）。启动时日志出现 `Ex Fake Player loaded (Minecraft 26.3 / Fabric)` 与 `Done (...)` 即可。
- `runClient/` 是独立的客户端工作目录，模组列表必须与服务端注册表一致：把 `run/mods/*.jar` 复制到 `runClient/mods/`（否则 Fabric 注册表同步失败会把客户端踢出）。`_test/run_render_flow.sh` 会自动完成复制。
- 停止服务端：`RCON_PORT=25590 node _test/rcon.cjs "stop"`（或者在 `runServer` 终端输入 `stop`）。
- 后台运行 `runServer` 时请把标准输入重定向到 `/dev/null`，不要用 `tail -f /dev/null | java ...` 之类保活管道，否则停止后会残留孤儿进程。

### 一键回归

服务器就绪后执行：

```bash
_test/run_regression.sh
# 把 examples/*.exfp 复制到 run/exfakeplayer/scripts/ 并串行执行；
# 服务器目录默认 run（EFP_SERVER_DIR 可覆盖），RCON_PORT 默认 25590
```

实测结果（`26.3-0.1.0`，2026-12-18，`./gradlew --offline runServer` + `yvanchuxiuzhen-0.1.0.jar`）：

| 脚本 | 结果 | 覆盖内容 |
| --- | --- | --- |
| `smoke263.exfp` | **PASS 16/16** | spawn / gamemode / fill / 传送 / 创造槽位 / 持久化数据 / 容器写入与读取 / 方块与血量观测 / dump state |
| `full263.exfp` | **PASS 55/55** | look+按住前进 / 跳跃+潜行 / 真实挖掘 / 箱子：containerset + openblock + menuslot + shift 点击 + close / blockdata merge（酿造台 `BrewTime`）/ 召唤 husk + attack / 药水效果 capture / chat + 聊天断言 / random / net fault / fixture arena + cleanup / reconnect 保留背包 |
| `net_fault263.exfp` | **PASS 23/23** | `net delay 2 2` + `net reorder on` 下传送与开箱同步、`net clear`、重连后背包（`creativegive emerald 5`）与容器状态保持 |
| `lang263.exfp` | **PASS 19/19** | `require mod yvanchuxiuzhen`、`set/calc/loop`、chat 断言、`useair`、op true/false、dump（history/nbt/full/cap/mem）、`kill` → `assert dead` → `respawn` → `assert alive` |
| `fixture263.exfp` | **PASS 23/23** | `fixture arena/platform/player`、`server tag ... add/remove`、`cleanup entities tag:`、`cleanup blocks`、净化效果断言 |
| `yvanchu263.exfp` | **PASS 11/11** | 与 `yvanchuxiuzhen` 联调：假玩家 `op true` 后 `cmd yvanchu levelup`，通过 `capture ... cap:yvanchuxiuzhen:persistent_data.player_data.jingjie` 读取附件 NBT 验证境界上升、`power > 0`、`assert cap yvanchuxiuzhen:persistent_data` |
| `skip263.exfp` | **SKIPPED** | `require mod mod_that_does_not_exist` 时整脚本跳过（CI 不算失败） |

合计 147 条断言全部通过 + 1 个 SKIPPED 脚本。每个 runId 的结果写入 `run/exfakeplayer/scripts/results/<runId>.json/.log/.xml` 与 `suite_<ts>.json`。

### 客户端渲染与视觉回归闭环

服务端就绪后执行 `_test/run_render_flow.sh`：脚本以 `EFP_CLIENT_AUTOJOIN=1` 启动 dev 客户端并等待进服，依次运行下列套件，结束时只关闭它自己启动的客户端（不会关闭服务端）：

```bash
_test/run_render_flow.sh
# 1) render263.exfp        服务端脚本触发客户端渲染 5 视图 + 导出 OBJ
# 2) vis_pass.exfp  #1     第一次 assert render 自动记录 baselines/vis263_case/front.png，第二次对比
# 3) vis_pass.exfp  #2     与已有基线对比
# 4) vis_fail_demo.exfp    整套金甲 → 预期 FAILED 并产出 actual.png + diff.png
# 5) vis_pass.exfp  #3     失败示例之后再次通过
```

实测结果（`26.3-0.1.0`，2026-12-21，OpenGL / NVIDIA，`runClient` 自动连接）：

| 步骤 | 结果 | 详情 |
| --- | --- | --- |
| `EFP_CLIENT_TEST_PLAYER=rendertarget ./gradlew --offline runClient` | **PASS** | 自动连接，输出 `front/left/back/top/iso` 512px PNG + `model.obj`（288 顶点 / 72 面）+ `model.mtl` + `skin.png`，进服约 2 秒后以退出码 0 结束 |
| `render263.exfp` | **PASS 2/2** | `rendertarget render views 512` → `client render done: rendered 5 views into ...`；`rendertarget render obj` → `OBJ exported: .../model.obj (72 faces)` |
| `vis_pass.exfp` 第 1 次 | **PASS 10/10** | 记录基线（`baselines/vis263_case/front.png`），随后 `diff=0.001736 (<= 0.020000)` |
| `vis_pass.exfp` 第 2 次 | **PASS 11/11** | `diff=0.000492` 与 `0.003834`，均 `<= 0.020000` |
| `vis_fail_demo.exfp` | **按预期 FAILED** | 金甲：`diff=0.314030 (> 0.020000)`，写出 `actual.png` + `diff.png` |
| `vis_pass.exfp` 第 3 次 | **PASS 11/11** | 失败示例后恢复正常 |
| `/efp render rendertarget views 384` / `obj`（RCON） | **PASS** | 远程请求 `#1`/`#2` 由在线客户端完成并写入服务端日志 |
| 重跑 `_test/run_regression.sh` | **PASS** | 仍为 147 条断言通过 + 1 个 SKIPPED |

---

## 命令参考（`/exfakeplayer`，别名 `/efp`）

所有命令需要权限等级 2（`Commands.LEVEL_GAMEMASTERS`）。伪玩家名参数支持 Tab 补全。26.3 使用 Brigadier 命令树：

```
/efp spawn <name> [<x> <y> <z>]      生成假玩家（默认命令执行者位置；控制台为世界出生点）
/efp remove <name> | list | info <name> | pos <name>
/efp diag <name> | menu <name> | recipecheck <name>

/efp key <name> <tap|press|hold|down|up> <key> [times] [interval]
    key: forward/back/left/right/jump/sneak/sprint/attack/use/drop/drop_all/swap_offhand/swing
/efp look <name> <yaw> <pitch> | lookat <name> <x y z> | move <name> <x y z>
/efp mine <name> [<x> <y> <z>]       完整破坏流程（省略坐标用准星目标）
/efp use <name> [holdTicks] | useon <name> <x y z> [face]
/efp attack <name> [entity] | interact <name> [entity] | interactat <name> [entity] [rx ry rz]
/efp slot <name> <0-8> | drop <name> [all] | swap|swing <name>
/efp chat <name> <message...> | cmd <name> <command...>

/efp openmenu <name> <inventory|crafting> | openblock <name> <x y z>
/efp recipe <name> <recipeId> [shift]
/efp click <name> <slot|find:item|-999> [left|right|shift|throw|throw_all|pickupall|offhand|swap[:N]|clone|double|middle]
/efp drag <name> <slots e.g. 1,2,3 or 1-9> [left|right|middle]
/efp find <name> <itemId> | close <name>
/efp button <name> <buttonId> | rename <name> <text...>
/efp editbook <name> <hotbarSlot> <page1|page2|...>
/efp sign <name> <x y z> <front|back> <line1> [line2] [line3] [line4]
/efp beacon <name> <effectId|none> [secondary] | trade <name> <index>
/efp pickitem <name> <slot>          26.3：按准星目标发 PickItemFromBlock/Entity（slot 参数保留兼容）

/efp kill <name> | respawn <name>
/efp gamemode <name> <survival|creative|adventure|spectator>
/efp creativegive <name> <itemId> [count] [snbt...]
/efp creativeset <name> <slot 1-45> <itemId> [count] [snbt...]
/efp ride <name> [entity] | dismount <name> | vehiclemove <name> <x y z> | paddle <name> <left> <right>
/efp op <name> <true|false>
/efp dump <name> [full|nbt|cap|mem|state|history]
/efp render <name> [views|obj] [size] [views]
/efp run <name> <action ...>         万能动作通道（与脚本动作语法一致）

/efp script run <file> [continue] [--json] | script list | script status | script stop <runId>
/efp selftest
```

补充说明：

- 创造槽位 `1-45` 为 26.3 创造物品栏编号（1-4 合成格、5-8 盔甲、9-35 主背包、36-44 快捷栏、45 副手）。
- `assert slot <i>` / `capture ... slot:<item>` 使用玩家背包容器下标（快捷栏 0-8、主背包 9-35、盔甲 36-39、副手 40）。
- SNBT 示例：`creativegive bot minecraft:diamond_sword 1 {display:{Name:"Test"}}`（`display.Name` 仍会映射到 `custom_name` 组件；其余 NBT 合并进 `custom_data` 组件）。

客户端命令（需真实客户端且已进入世界）：

```
/efpclient render views <player> [size] [views]
/efpclient render obj <player>
/efpclient render list
```

---

## 客户端渲染：视图、OBJ、视觉回归

所有客户端导出都在客户端渲染线程执行，输出到 `<runClient>/exfakeplayer/`：

- `renders/<player>_<timestamp>/` — `front.png`、`left.png`、`back.png`、`top.png`、`iso.png`（默认 512px，64–2048），或 OBJ 导出的 `model.obj` + `model.mtl` + `skin.png`
- `baselines/<name>/<view>.png` — 该基线第一次被 `assert render` 使用时自动记录
- `renders/<player>_<timestamp>_compare/` — `actual.png`，像素有差异时另有 `diff.png`（红色 = 不一致像素，灰色 = 一致像素）

触发方式：

- 客户端命令：`/efpclient render views <player> [size] [front,left,back,top,iso]`、`/efpclient render obj <player>`、`/efpclient render list`
- 服务端命令：`/efp render <假玩家> [views|obj] [size]`
- 脚本动作：`rendertarget render views 512`、`rendertarget render obj`（等待客户端往返完成后才继续）
- 脚本断言：`assert render [player] <view> <baseline> <threshold>` — 在在线客户端上离屏渲染单视图并与 `baselines/<baseline>/<view>.png` 比较；第一次调用自动记录基线并视为通过。像素比较规则：两侧全透明视为相同，否则 alpha 或任一颜色通道差值超过 8 记为差异像素；`diff > threshold` 时断言失败并留下 `actual.png` + `diff.png`。
- 自动化环境变量：`EFP_CLIENT_AUTOJOIN=1`（约 20 秒后自动连接并保持在线）、`EFP_CLIENT_TEST_PLAYER=<假玩家>`（自动连接，进服 60 tick 后渲染 5 视图 + OBJ 然后退出）、`EFP_CLIENT_TARGET=host:port`（默认 `127.0.0.1:25565`）

补充说明：

- 渲染是异步的：渲染通道当帧立即录制，像素通过 `CommandEncoder#copyTextureToBuffer` 写入映射的 `GpuBuffer`，由下一两帧的 `RenderSystem.executePendingTasks()` 回调写 PNG 并释放资源；`render` 动作/命令/`assert render` 会等待该往返（或 20 秒超时）。
- 视图光照固定为 `Lighting.Entry.ENTITY_IN_UI` 与 `LightCoordsUtil.FULL_BRIGHT`；画面里只有玩家模型（含盔甲层、披风/袖裤外层、名牌与阴影片），背景透明，不渲染世界地形。512px 下同一假人连续两次渲染约有 0.05%–0.4% 的像素差异（边缘抗锯齿），远低于常用的 0.02 阈值。
- OBJ 导出不需要 GPU：直接遍历 `PlayerModel` 的各部件（`model.root().visit(...)` 读取 `ModelPart.Cube#polygons`，12 个立方体 → 72 个四边形 / 288 个顶点，`y = 1.5 - y` 翻转便于 Blender 查看），`skin.png` 从 `TextureManager` 获取（下载皮肤走 `DynamicTexture#getPixels()`，原版默认皮肤走 `ReloadableTexture#loadContents(...)`）。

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

// 动作事件（Fabric：静态订阅，无全局事件总线）
FakePlayerActionEvent.registerListener(e ->
        LOGGER.info("{} -> {} = {}", e.getPlayerName(), e.getAction(), e.getActionResult()));
```

`execute()` 支持与命令/脚本完全一致的动作语法，返回 `ActionResult`（`SUCCESS` / `STARTED` / `FAILED` / `CANCELLED` + `message()` + `data()`）。
其他 API：`ExFakePlayerApi.remove(server, name)`、`list(server)`、`runScript(server, scriptName, source, initiator, failFast)`。

---

## 测试扩展 SPI（插件）

其他模组无需修改本框架源码，即可通过 `com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin` 扩展动作/断言/capture/夹具。加载方式（可同时使用，按 `id()` 去重）：

- **事件订阅（Fabric）**：在自己的 `ModInitializer` 中订阅；框架在 `ServerLifecycleEvents.SERVER_STARTING` 阶段发布一次，早于任何命令/脚本执行：

  ```java
  public class MyMod implements ModInitializer {
      @Override public void onInitialize() {
          ExFakePlayerTestPluginEvent.registerListener(event -> event.register(new MyTestPlugin()));
      }
  }
  ```

- **ServiceLoader**：在 jar 内提供 `META-INF/services/com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin`，内容为实现类全限定名（public 无参构造器）。

插件在 `TestExtensions` 上注册（Java 25 可用 lambda）：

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

内置动作/断言/夹具优先；插件建议使用带命名空间的名字（如 `mymod:xxx`）避免冲突。26.3 版**没有**内置的 `yvanchuxiuzhen`/法宝专用插件；`examples/yvanchu263.exfp` 演示了用通用能力（`cmd` + `capture ... cap:<attachment>.<nbtPath>`）联调 `yvanchuxiuzhen`。

---

## 脚本 DSL

脚本目录：`<serverDir>/exfakeplayer/scripts/`，扩展名 `.exfp`。运行时结果写入 `scripts/results/<runId>.log`（以及 `.json`/`.xml`）。

```text
# 注释
despawn demo_bot
spawn demo_bot at 2 200 2          # 指定坐标生成
wait 20                            # 等待 20 tick
server gamemode creative demo_bot  # 服务器控制台执行原版命令
server fill 0 199 0 4 199 4 minecraft:stone
demo_bot move 2.5 200 2.5
demo_bot mine 2 199 0              # 完整破坏流程（等待完成）
demo_bot assert block 2 199 0 minecraft:air
demo_bot key hold forward 10
demo_bot dump full

# 变量与表达式
set acc 0
loop 3 as i {                      # 循环变量 i = 0,1,2
    calc acc ${acc} + 2            # 四则运算：+ - * / % 与括号
    demo_bot chat iter ${i}
}
assert var acc 6                   # 变量断言（数值容错比较）
capture px demo_bot x              # 读取玩家字段到变量
capture pz demo_bot z
demo_bot assert pos ${px} 200 ${pz} 0.5

# 条件等待：每 tick 轮询，复用断言条件，默认 600 tick 超时
demo_bot waituntil pos 10 64 10 1.0 timeout 200
waituntil block 10 63 5 minecraft:stone timeout 100
waituntil demo_bot alive timeout 100
log tick=${tick} rand=${rand:1:100}
```

语句一览：

- 全局：`spawn <name> [at x y z]`、`despawn <name>`、`wait <ticks>`、`say <text>`、`log <text>`、`stop`、`server <command...>`、`require mod <modId>`、`assert ...`
  - `require mod <modId>`：模组未加载时脚本以 `SKIPPED` 结束（CI 视为跳过，不算失败）
- 变量：`set <name> <value...>`、`calc <name> <expr...>`、`capture <var> ...`
  - 玩家 capture 字段：`x/y/z/yaw/pitch/health/food/xp/selectedslot/vehicle/alive`、`slot:<itemId>`、`count:<itemId>`、`pd:<key>`（exfakeplayer 自己的持久化附件）、`state:<snapshotKey>`
  - `cap:<capabilityNameContains>.<field>`：按名称包含查找玩家身上的 Fabric Data Attachment；值为 Java 对象时读取 getter/字段，值为 `CompoundTag` 时按 NBT 路径导航（点号 + `[n]` 下标）。例：`capture jj xiu_bot cap:yvanchuxiuzhen:persistent_data.player_data.jingjie`
  - 世界观测：
    - `capture <var> e:<selector> health|type|name|x|y|z|alive|effect:<effectId>|effectamp:<effectId>` — `effect:` 返回剩余 tick（无效果为 0），`effectamp:` 返回等级（无效果为 -1）
    - `capture <var> block <x> <y> <z> <nbtPath>` — 读取方块实体 NBT（`saveWithFullMetadata`），如 `BrewTime`、`Items[0].id`
    - `capture <var> container <x> <y> <z> <slot>` — 容器槽位物品 id（空槽为 `minecraft:air`）
  - 替换：`${name}`、`${tick}`、`${rand:min:max}`
- 断言：
  - `assert var <name> <expected>` 或 `assert var <name> <op> <value>`（`> >= < <= = == !=`）
  - `assert block <x> <y> <z> <blockId>`
  - `assert blocknbt <x> <y> <z> <nbtPath> [<op>] <value>`
  - `assert container <x> <y> <z> <slot> <itemId|empty>`
  - `assert entity <selector> exists|notexists|health <op> <value>|effect <effectId> <op> <ticks>`
  - 插件断言：`assert <pluginAssertName> ...`
- 玩家断言（`<name> assert <...>`）：
  `alive|dead|held <item>|inv <item> [minCount]|slot <i> <item>|menuslot <i> <item>|cursor <empty|itemId>|menu <name>|health <op> <value>|pos <x> <y> <z> [tol]|block <x y z> <id>|cap <nameContains>|chat <text...>|riding|notriding`
- 循环：`loop <count> [as <var>] { ... }`
- 测试状态控制（玩家动作）：
  - `useair [times]` — 直接发 `ServerboundUseItemPacket`，不做射线
  - `sneak <on|off|toggle>` — 发 `ServerboundPlayerInputPacket(Input.shift)` 并同步潜行状态
  - `pdset <key> <value>` / `pdget <key>` — 玩家持久化 NBT（`exfakeplayer:persistent_data` 附件，`copyOnDeath`）；值自动识别 bool/int/long/double/string
  - `blockdata merge <x> <y> <z> <snbt>` — 读当前完整 NBT、深度合并 SNBT 后 `loadWithComponents` 写回（只能改该方块实体实际保存/读取的键，如需保留任意键请写模组自己的数据格式）
  - `containerset <x> <y> <z> <slot> <item> [count] [snbt]`（`empty`/`air` 清空）
  - `cooldown clear [itemId|all]` — 反射清空 `ItemCooldowns` 内部冷却表（26.3 冷却组按 `Identifier` 记录）
  - `fixture platform <radius>` / `fixture arena [radius]` / `fixture player` / `fixture playerdata`
  - `cleanup entities tag:<tag>|type:<entityId>|@e[...]`（跳过玩家）、`cleanup blocks <x1> <y1> <z1> <x2> <y2> <z2>`（上限 32768 格）
  - `random seed <long>` / `random next <double>`
  - `net delay <ticks> [jitter]` / `net reorder <on|off>` / `net clear` / `net status`
  - `disconnect` / `reconnect`
  - `render [target] [views|obj] [size] [views]`
- 条件等待：`waituntil <block|blocknbt|entity|container|var|player ...> [timeout <ticks>]`（默认 600 tick）
- 失败策略：默认遇到失败立即停止（`/efp script run <file>`）；`/efp script run <file> continue` 继续执行。

---

## 结构化结果与 CI

- `results/<runId>.json` — 状态（`COMPLETED`/`FAILED`/`STOPPED`/`SKIPPED`）、成功/失败数、耗时（ticks 与 ms）、文件路径与 `cases[]`。
- `results/<runId>.xml` — JUnit XML（`<testsuite>`、`<testcase>`、`<failure>`、`<skipped>`）。
- 机器可读启动回执：`efp script run <file> --json [continue]` → 单行 JSON（`runId`、`json` 路径）。
- 顺序执行 CI 套件：

```bash
node _test/run_suite.cjs smoke263.exfp full263.exfp
# 环境变量：RCON_HOST / RCON_PORT（默认 25575，26.3 测试服请设 25590）/ RCON_PASS / EFP_SUITE_TIMEOUT
```

`_test/run_regression.sh` 会复制 `examples/` 下的脚本到 `run/exfakeplayer/scripts/` 并串行跑完整套件（`RCON_PORT` 默认 25590）。

### 故障注入与确定性随机

- `random seed <long>` 反射改写 `level.getRandom()` 的 `AtomicLong` 内部种子：`(seed ^ 0x5DEECE66DL) & (2^48-1)`。
- `random next <double>` 固定目标低 27 位、枚举 2^21 个候选反推两代 LCG 状态，报告并设定最接近目标的状态（误差 ≤ 2^-26）。
- `net delay/reorder` 把 Clientbound 包积压在模拟客户端中延迟投递（同一 tick 内可选倒序）；`net clear` 立即投递。
- `reconnect` 移除玩家（服务端保存 playerdata）后以同一 UUID、位置、游戏模式重新 `spawn`；`spawn` 会按原版登录流程加载 playerdata，背包与容器状态保持（`net_fault263.exfp` 断言）。

---

## dump 输出

`/efp dump <name> full` 在 `run/exfakeplayer/dumps/` 生成 JSON `{dumpedAt, serverTick, kind, identity, data}`：

- `identity`：`name`/`uuid`/`entityId`/`dimension`/`x`/`y`/`z`/`yaw`/`pitch`/`alive`/`health`/`maxHealth`/`absorption`/`food`/`saturation`/`xpLevel`/`xpProgress`/`gameMode`/`selectedSlot`/`onGround`/`sneaking`/`sprinting`/`swimming`/`fallFlying`/`deathTime`、`blockPos`、`attributes`、`effects[]`、`tags[]`、`inventory`（非空槽位，含 `custom_data` NBT）
- `dump full`：`nbt`（`saveWithoutId` → `TagValueOutput`）、`state`（controller 快照）、`menu`、`capabilities`（Fabric attachment 枚举）、`memory`（JVM 内存/GC/线程/类加载 + 玩家对象字段树）、`history`、`client`（模拟客户端统计与 `packetTypes`）；另写 `*_full.snbt`
- `dump nbt` / `dump mem` / `dump state` / `dump history` / `dump cap` 分别输出对应部分。

---

## 实现原理（26.3 / Fabric 适配要点）

1. **真实玩家加入**：`new ServerPlayer(server, level, new GameProfile(uuid, name), ClientInformation.createDefault())`；按原版 `PrepareSpawnTask#spawn` 的做法，用 `PlayerList#loadPlayerData(new NameAndId(uuid, name))` + `player.load(TagValueInput.create(...))` 恢复 playerdata，然后 `PlayerList#placeNewPlayer(new Connection(PacketFlow.SERVERBOUND), player, new CommonListenerCookie(profile, 0, ClientInformation.createDefault(), false))`。离线 UUID 为 `OfflinePlayer:<name>` 的 name UUID。
2. **模拟客户端**：`SimulatedClient` 反射把 `EmbeddedChannel` 注入 `Connection.channel`；服务端发出的 Clientbound 包进入出站队列，`pump()` 逐个读取：
   - `ClientboundPlayerPositionPacket`：先 `connection.resetPosition()`（把 listener 的 `firstGood/lastGood` 同步到已应用传送的当前位置——26.3 的 `handleAcceptTeleportPacket` 会接着走 `handlePlayerPositionChange` 的速度校验，不同步会陷入 `moved too quickly → teleport` 死循环），再 `handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(id, x, y, z, yRot, xRot))` 并 `handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket())`（26.3 只有客户端回报 loaded 后 `hasClientLoaded()` 才为真，玩家动作/交互/命令包才会被处理）。
   - 聊天：记录 `ClientboundSystemChatPacket`（`overlay` 记为 actionbar）、`ClientboundPlayerChatPacket`（`unsignedContent` 或 `body.content()`）、`ClientboundDisguisedChatPacket`。
   - 界面/槽位：`ClientboundOpenScreenPacket`、`ClientboundSetHeldSlotPacket`；断开：`ClientboundDisconnectPacket`。
   - 故障注入模式下出站包进入延迟队列，由 `tick(serverTick)` 或 `clearNetworkFault()` 投递。
3. **tick 驱动**：`ServerTickEvents.START_SERVER_TICK` → `tickPre()`：`keys.tickPre()` 写入移动输入（`xxa/zza/jumping/setShiftKeyDown/setSprinting`）后调用 `player.doTick()`（真实连接由 `ServerGamePacketListenerImpl#tick` 驱动玩家 tick，模拟连接不调用它）。`END_SERVER_TICK` → `tickPost()`：模拟客户端 tick/pump、GUI/载具 tick、发送 `ServerboundMovePlayerPacket.PosRot(x, y, z, yRot, xRot, onGround, horizontalCollision)` 并随后发送 `ServerboundClientTickEndPacket.INSTANCE`。
   - **26.3 关键规则**：每个 tick 至多一个带位置的移动包，并以 `ServerboundClientTickEndPacket` 结束本 tick（重置 `receivedPositionThisTick`、`receivedMovePacketCount`），否则下一 tick 的位置包会被判为 `Invalid move player packet received` 而踢出假人。
4. **按键与动作**：移动键写输入；动作键直接调用 `PlayerActions`（`attack` → `ServerboundAttackPacket`；`interact`/`interactat` → `ServerboundInteractPacket(entityId, hand, location, shift)`，`location` 是相对实体位置；`swing` → `ServerboundPunchPacket.INSTANCE`；`sneak`/`dismount` → `ServerboundPlayerInputPacket(new Input(..., shift, sprint))`；`useon` → `ServerboundUseItemOnPacket(hand, BlockHitResult, sequence)`；`use`/`useair` → `ServerboundUseItemPacket(hand, sequence, yRot, xRot)`）。
5. **破坏流程**：`ServerboundPlayerActionPacket` START，本地按 `getDestroyProgress` 累积进度，`handleBlockBreakAction` 完成后发 STOP；超时发 ABORT。
6. **GUI**：`ServerboundContainerClickPacket(containerId, stateId, (short) slot, (byte) button, ContainerInput, changedSlots, HashedStack)` → `handleContainerClick` → `AbstractContainerMenu#clicked`。`changedSlots` 发空表、`carriedItem` 发 `HashedStack.EMPTY`，点击逻辑由服务端真实执行，之后的 `broadcastChanges()` 把结果同步回模拟客户端。`ContainerInput` 取值：`PICKUP`（左/右键）、`QUICK_MOVE`（shift）、`THROW`（drop: button 0 丢一个 / 1 丢整组）、`PICKUP_ALL`（双击）、`SWAP`（offhand=40 / swap:N）、`CLONE`（创造模式中键）、`QUICK_CRAFT`（拖拽，button = stage | (type << 2)）。
7. **玩家持久化数据**：Fabric Data Attachment（`AttachmentRegistry.builder().initializer(CompoundTag::new).persistent(CompoundTag.CODEC).copyOnDeath()`，id `exfakeplayer:persistent_data`）；`dump cap` 反射 `AttachmentRegistryImpl.attachmentRegistry` 枚举所有已注册附件，`capture cap:` 支持 Java 对象字段与 `CompoundTag` 的 NBT 路径两种读取方式。
8. **随机控制**：`RandomControl` 反射改写 `level.getRandom()`（`LegacyRandomSource`）的 `AtomicLong` 种子。
9. **网络通道**：Fabric `CustomPacketPayload`（`PayloadTypeRegistry.clientboundPlay()/serverboundPlay()` 注册 4 个 payload：`render_request`/`render_result`/`compare_request`/`compare_result`）；服务端 `ServerPlayNetworking.send/registerGlobalReceiver`，客户端 `ClientPlayNetworking`（在 `ExFakePlayerClient` 中注册）；`RenderRequests` 维护请求表并 400 tick 超时。
10. **客户端离屏渲染（26.3 管线）**：客户端渲染线程上的任务先 `EntityRenderDispatcher#extractEntity(entity, 1.0F)` 提取一次渲染状态，再对每个视图构造 `CameraRenderState`（视点 `pos`；仅含旋转的 `viewRotationMatrix` 压入 `RenderSystem.getModelViewStack()`；`orientation` = 视图旋转的共轭）和独立的 `Projection`（`setupPerspective(0.05, 100, 35°, size, size)`，经自建 `ProjectionMatrixBuffer` 上传并 `RenderSystem.setProjectionMatrix`）。实体以相机相对偏移（`state.x - eye.x` 等）提交到私有 `SubmitNodeStorage`（走经典透明阶段）；`GameRenderer#featureRenderDispatcher()`（`prepareFrame` + `renderAllFeatures`）在私有 `TextureTarget`（`RGBA8_UNORM` + `D32_FLOAT`，清为透明 / 深度 0.0）上的独立 `RenderPass` 中绘制，`RenderSystem.bindDefaultUniforms` 绑定默认 uniform。结束后恢复投影缓冲、模型视图栈、光照与雾 uniform。颜色纹理通过 `CommandEncoder#copyTextureToBuffer` 异步回读到映射的 `GpuBuffer`，回调中按 `NativeImage#setPixelABGR` 翻转行序写 PNG 并释放缓冲与纹理。着色器光照用 `Lighting.Entry.ENTITY_IN_UI`，`state.lightCoords` 固定为 `LightCoordsUtil.FULL_BRIGHT`；名牌与阴影片来自提取的渲染状态。`ObjExporter` 不需要 GPU：遍历 `model.root()` 写出每个 `ModelPart.Cube` 多边形，`skin.png` 取自 `DynamicTexture#getPixels()` 或 `ReloadableTexture#loadContents(...)`。
11. **调试中修掉的 26.3 运行时坑**（供后续维护参考）：
    - `handleAcceptTeleportPacket` 触发 `handlePlayerPositionChange` 速度校验 → 需先 `connection.resetPosition()`（见上）；
    - 同一 tick 第二个位置包被踢 → 必须发 `ServerboundClientTickEndPacket`；
    - 死循环 `moved too quickly` 会卡死服务端主线程（RCON 超时）；
    - `PlayerList` 的 `remove` 会 `save(player)`，但 `placeNewPlayer` 不读档 → `spawn` 需自己按 `PrepareSpawnTask` 方式加载 playerdata，否则重连丢背包；
    - 26.3 的 `ClientboundPlayerChatPacket` 替代了原来的 SystemChat 聊天路径，`assert chat` 需捕获玩家聊天包；
    - `GameRules`/天气/时间重写：`GameRules.SPAWN_MOBS/ADVANCE_TIME/ADVANCE_WEATHER/MOB_GRIEFING`、`WeatherData`、`/time set 1000`；
    - 僵尸/骷髅等白天会燃烧（`capture health` 得到 19 而非 20），测试目标用 husk 或戴头盔。

---

## 与 1.21.1 NeoForge 版本的差异 / 26.3 特有事项

- **客户端渲染**：`ViewRenderer` / `CompareRenderer` / `ObjExporter` 已移植到 26.3 的 SubmitNodeCollector / `FeatureRenderDispatcher` 管线（见“实现原理”第 10 条）；`/efpclient` 命令、自动连接与远程请求/回执通道均已用真实 dev 客户端验证（`_test/run_render_flow.sh`）。
- **SPI 事件**：Fabric 无全局事件总线 → `ExFakePlayerTestPluginEvent.registerListener(...)` / `FakePlayerActionEvent.registerListener(...)` 静态订阅，替代 NeoForge 的 `@EventBusSubscriber`。
- **数据附件**：NeoForge Data Attachment / capability 枚举改为 Fabric `AttachmentType` + 反射注册表枚举；`persistentData`（NeoForge 的 `getPersistentData()`）改为 `PersistentData` 附件。
- **`blockdata merge`** 只能修改该方块实体 `loadAdditional` 实际读取的键（如 `minecraft:brewing_stand` 的 `BrewTime`、`minecraft:furnace` 的 `lit_time_remaining`）；写入草稿键不会被保存。
- **`pickitem`**：26.3 无按背包槽位选取的包，改为按准星目标发 `ServerboundPickItemFromBlockPacket`/`ServerboundPickItemFromEntityPacket`。
- **`sneak` / `dismount`** 不再用 `ServerboundPlayerCommandPacket.PRESS/RELEASE_SHIFT_KEY`（26.3 已删除），改发 `ServerboundPlayerInputPacket(Input)`。
- **`assert chat` 是玩家作用域**（`<player> assert chat <text>`），检查该假玩家模拟客户端收到的聊天；没有服务器级的 `assert chat`/`chatnot`。
- **`recipe`**：通过 `RecipeManager#listDisplaysForRecipe` 反查 `RecipeDisplayId`，无展示条目的配方会失败。
- **无内置 `yvanchuxiuzhen`/法宝专用插件**：通用 `cmd` + `capture cap:` NBT 路径已能联调（见 `yvanchu263.exfp`）。
- **服务器属性**：测试服 `enforce-secure-profile=false`（`bot chat` 广播为未签名消息，日志会标 `[Not Secure]`）。
- **`mobGriefing`/`doMobSpawning` 等**：26.3 规则名改为下划线风格（`spawn_mobs`/`mob_griefing`/`advance_time`/`advance_weather`），`fixture arena` 已按新名字设置。

---

## 已知限制

- `runClient/` 必须包含与服务端相同的模组（`run/mods/*.jar`），否则 Fabric 注册表同步会拒绝客户端；测试服 `run/server.properties` 已配为 `white-list=false`、`max-players=16`，真实 dev 客户端可与假玩家同时在服。
- 离屏视图只包含玩家模型（含盔甲层、披风/袖裤外层、名牌与阴影片），绘制在透明背景上：姿态取任务执行时（`partialTicks = 1.0`）、固定相机相对光照，不渲染世界地形；离屏路径固定走经典透明阶段，不受 `improvedTransparency` 选项影响。
- `assert render` 需要在线真实客户端，否则请求立即失败（`no real client connected`）；用 `_test/run_render_flow.sh` 或 `EFP_CLIENT_AUTOJOIN=1 ./gradlew --offline runClient` 启动客户端。
- `/efpclient render ...` 聊天命令与远程请求走同一套渲染任务队列（任务路径已由自动测试与远程测试覆盖），但聊天命令本身未用自动化脚本实际点击执行。
- 离线服务器下假玩家使用默认皮肤。
- `/efp cmd` 使用假玩家自己的权限；执行需要 OP 的模组命令前先 `bot op true`（会写入 `ops.json`）。
- 载具：`vehiclemove` 是数据包驱动的瞬移式同步，`paddle` 只发划桨动画包，不模拟完整客户端船物理。
- `fixture arena` 的 `time set 1000` 依赖原版 `/time` 命令；`fixture playerdata` 删除 playerdata 后重新登录（重新登录会加载 playerdata，所以删除后才能得到全新角色）。
- 脚本中 `waituntil` 复用断言条件。
- `cleanup blocks` 上限 32768 格；`fixture platform/arena` 只影响假人所在区块已加载的方块。

---

## 目录结构

```
26.3exfakeplayer/
├─ build.gradle / gradle.properties / settings.gradle   Loom 1.17.21 + Gradle 9.5.1 wrapper + Java 25 toolchain
├─ src/main/java/com/lisheng/exfakeplayer/
│  ├─ ExFakePlayerMod.java            主入口（ModInitializer：网络/命令/事件/插件注册）
│  ├─ api/                            公共 API（spawn/remove/get/list/runScript/ActionResult/FakeKey/事件）
│  │  └─ test/                        测试扩展 SPI（ExFakePlayerTestPlugin/TestExtensions/TestContext/事件）
│  ├─ command/ExFakePlayerCommand.java /efp 命令树（Brigadier）
│  ├─ network/ExFakePlayerNetwork.java Fabric CustomPacketPayload 通道（render/compare 消息）
│  ├─ server/
│  │  ├─ FakePlayerManager            注册表与 spawn/remove（含 playerdata 加载）
│  │  ├─ FakePlayerController         玩家门面（tickPre/tickPost/调度/历史/重绑）
│  │  ├─ SimulatedClient              模拟客户端（EmbeddedChannel 注入/传送 ack/聊天捕获/故障注入）
│  │  ├─ PersistentData               玩家持久化 NBT（Fabric Data Attachment）
│  │  ├─ RenderRequests               服务端 → 客户端渲染/比较请求表
│  │  ├─ ServerDiagnostics            diag/recipecheck
│  │  ├─ action/                      按键/动作/挖掘/GUI/载具/夹具/调度器/随机/射线
│  │  ├─ dump/DumpService             身份/NBT/附件/内存 dump（CapabilityAccess 反射附件注册表）
│  │  ├─ plugin/PluginManager         测试插件注册表（ServiceLoader + 事件）
│  │  └─ script/                      DSL 解析/执行/管理（ScriptParser/ScriptRunner/ScriptManager）
│  └─ util/                           文件与文本工具
├─ src/main/resources/fabric.mod.json mod 元数据（版本号 ${version} 展开）
├─ src/client/java/com/lisheng/exfakeplayer/client/
│  ├─ ExFakePlayerClient.java         客户端入口（ClientModInitializer）
│  ├─ ClientSetup.java                /efpclient 命令、自动连接/自动化、远程请求接收、异步任务队列
│  ├─ ViewRenderer.java               26.3 离屏多视图渲染（SubmitNodeStorage/FeatureRenderDispatcher + 异步回读）
│  ├─ CompareRenderer.java            视觉回归：基线记录 / 像素比对 / diff.png
│  ├─ ObjExporter.java                PlayerModel → OBJ+MTL+skin.png
├─ examples/                          smoke263 / full263 / net_fault263 / lang263 / fixture263 / yvanchu263 / skip263 / render263；visual/vis_pass + vis_fail_demo
├─ _test/                             rcon.cjs / run_suite.cjs / run_regression.sh / run_render_flow.sh
└─ run/                               测试服务端工作目录（eula/server.properties/config/mods/yvanchuxiuzhen-0.1.0.jar；世界与日志本地生成）
```
