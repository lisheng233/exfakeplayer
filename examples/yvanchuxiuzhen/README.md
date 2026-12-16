# 用 Ex Fake Player 测试 yvanchuxiuzhen（联调说明）

本目录的 `smoke.exfp` 是第一个「真实模组落地」测试脚本：由 Ex Fake Player 生成真实假玩家，
驱动修仙模组的命令与机制并做断言。

## 一次性配置

1. **构建 exfakeplayer 的 official 映射 jar**（dev 环境联调专用；`fg.deobf`/生产 jar 在 dev 运行时不兼容，需用编译产物打包）：

   ```bash
   cd 1.20.1exfakeplayer
   ./gradlew build
   rm -rf build/devmod && mkdir -p build/devmod
   cp -r build/classes/java/main/* build/devmod/
   cp -r build/resources/main/* build/devmod/
   "$JAVA17/bin/jar" --create --file build/exfakeplayer-devmod.jar -C build/devmod .
   ```

2. **修仙项目 `build.gradle` 加本地依赖**（已添加，移除即恢复）：

   ```gradle
   implementation files('../1.20.1exfakeplayer/build/exfakeplayer-devmod.jar')
   ```

3. **修仙项目 `run/server.properties` 启用 RCON**（已添加）：

   ```
   enable-rcon=true
   rcon.password=efptest
   rcon.port=25575
   ```

4. **道伤配置**（`run/config/yvanchuxiuzhen-common.toml`，道伤断言需要）：

   ```toml
   enableDaoshang = true
   ```

5. **复制脚本**：

   ```bash
   cp examples/yvanchuxiuzhen/smoke.exfp ../1.20.1yvanchuxiuzhen/run/exfakeplayer/scripts/
   ```

## 运行

```bash
cd 1.20.1yvanchuxiuzhen
./gradlew runServer
# 另开终端（RCON 客户端在 exfakeplayer 项目里）：
node ../1.20.1exfakeplayer/_test/rcon.cjs "efp script run smoke.exfp"
# 结果：
cat run/exfakeplayer/scripts/results/smoke*.log
```

## smoke 覆盖内容

| 步骤 | 命令/动作 | 断言 |
| --- | --- | --- |
| 假人生成 | `spawn xiu_bot` + 创造模式 + 平台 | `assert alive` |
| capability 附加 | `capture jj0 xiu_bot cap:IYvanchuxiuzhenData.jingjie` | `assert var jj0 0`（凡人） |
| 破境 | `server yvanchu levelup 5 xiu_bot` | `jingjie=5`、`powerMax >= 升级前`（0→500） |
| 道伤 | `server yvanchu daoshang 10 xiu_bot` | `pd:daoshang = 10`（persistentData），再 clear |
| 道途 | `xiu_bot cmd "xiuxian path info"` / `"xiuxian path set demonic"` | `assert chat 道途`、`assert chat 魔道` |
| 迷你劫 | `xiu_bot cmd "xiuxian tribulation mini"`（魔修+创造免伤） | `assert chat 迷你劫`、40 tick 后 `assert alive` |
| 灵脉 | `server lingmai createat 1 0 199 0` + `xiu_bot cmd "lingmai info"` | `assert chat 灵脉`（1 阶 @ 0,199,0） |
| dump | `dump cap` / `dump full` | 输出到 `run/exfakeplayer/dumps/` |

## 实测结果（2026-12-06）

```
STATE: COMPLETED (script completed) successes=25 failures=0
```

`dump cap` 中可看到玩家 capability：
`net/mcreator/yvanchuxiuzhen/capability/IYvanchuxiuzhenData`（jingjie=5, cultivationPath=DEMONIC, dataVersion=2 等）。

---

## 子模组联调：法宝（fabaokuozhan）+ 炼丹（yvanchuliandan）

### 一次性配置（已在本仓库与修仙项目完成）

1. 修仙项目 `1.20.1yvanchuxiuzhen/libs/` 放入三份生产 reobf jar：
   `yvanchuyaoshou-1.1.0.jar`、`fabaokuozhan-1.1.0.jar`、`yvanchuliandan-1.1.0.jar`
2. 修仙项目 `build.gradle` 添加 `flatDir { dirs 'libs' }` 仓库与依赖（已注释说明可移除）：

   ```gradle
   implementation fg.deobf("yvanchuyaoshou:yvanchuyaoshou:1.1.0")
   implementation fg.deobf("fabaokuozhan:fabaokuozhan:1.1.0")
   implementation fg.deobf("yvanchuliandan:yvanchuliandan:1.1.0")
   ```

3. 复制脚本：

   ```bash
   cp examples/yvanchuxiuzhen/fabao_liandan.exfp ../1.20.1yvanchuxiuzhen/run/exfakeplayer/scripts/
   ```

### 运行

```bash
node ../1.20.1exfakeplayer/_test/rcon.cjs "efp script run fabao_liandan.exfp"
cat ../1.20.1yvanchuxiuzhen/run/exfakeplayer/scripts/results/fabao_liandan*.log
```

### fabao_liandan.exfp 覆盖

| 步骤 | 操作 | 断言/结果 |
| --- | --- | --- |
| 假人 | 生成 + 创造 + 平台 + 破境（jingjie=5） | `assert var jj 5` |
| 法宝认主 | 主手 `fabaokuozhan:fabao04`（青虹剑），副手伪造已鉴定精血：`fabaokuozhan:caiitem04` + `{caiitem:4, display:{Name:'{"text":"fabao_bot的精血"}'}}`；`fabao_bot fabaobind`（框架反射调用 `BoundTreasureManager.bindWithBlood`） | `精血相融，已绑定本命法宝：青虹剑（法器·2阶）` |
| 法宝状态 | `fabaostatus`（反射 `BoundTreasureManager.get`） | `fabao04 stage=2 growth=0 affinity=0 broken=false` |
| 炼丹炉 GUI | `setblock` 放置 `yvanchuliandan:liandan_0101` → 空手 `openblock` → `assert menu Liandan` | `LiandanGUIMenu (43 slots)` |
| 放入灵草 | `creativegive yvanchuliandan:caoyao_01` → `click find:...` → `click 1 left` | `assert menuslot 1 yvanchuliandan:caoyao_01` |
| 关闭/恢复 | `close` | `assert menu Inventory` |
| dump | `dump state` / `dump cap` / `dump full` | 输出到 `run/exfakeplayer/dumps/` |

实测：`STATE: COMPLETED successes=25 failures=0`（2026-12-06 21:53，四模组联调服务器：修真本体 + 妖兽 + 法宝 + 炼丹 + 本框架）。

### 注意

- 修仙 dev 服务器的 `spawn-protection=16` 会阻止非 OP 在出生点附近交互方块；脚本中已对假人执行 `op true`。若把测试平台移出保护区（距世界出生点 x/z > 16 格）则不需要 OP。
- 法宝认主走的是服务端业务方法（等价于客户端发送 `TreasureActionPacket("bind")` 后的处理）；框架的 `fabaobind/fabaostatus/fabaounbind` 为反射集成，模组未加载时会返回 "fabaokuozhan mod not loaded"。
- `menuslot` 断言检查的是**当前打开的菜单**槽位索引（GUI 内槽位，与背包下标不同）。

## 说明与限制

- 联调依赖是**本地 official 映射 jar**（不要发布）；不需要测试时删除 `build.gradle` 中那一行即可。
- `dump` 的 capability 输出为字段反射（如 `powerMax` 是属性派生值，不在字段里）；脚本 `capture cap:<name>.<field>` 会优先调用 getter，因此能取到 `powerMax` 这类派生值。
- 远程渲染导出需要客户端联机；修仙 dev 服务器 `online-mode=true` 时离线客户端无法登录，如需渲染可先把 `run/server.properties` 的 `online-mode` 改为 `false`，再配合 `EFP_CLIENT_AUTOJOIN=1 ./gradlew runClient`（见 exfakeplayer README）。
