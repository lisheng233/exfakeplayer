# yvanchuxiuzhen 1.21.1 回归脚本

这些脚本由 1.20.1 套件移植而来，已在 NeoForge 21.1.249 / Minecraft 1.21.1 实测通过：

| 脚本 | 覆盖 | 实测 |
|---|---|---|
| `fabao_upgrade.exfp` | 九级鼎炉 + 星陨·极 / 血煞·极晋级 + 鼎炉等级不足 + 随机失败/成功（`random next`） | 85/85 |
| `fabao_skills.exfp` | 11 件法宝 skill1 伤害/范围 + skill2 抽测 | 121/121 |
| `fabao_skill_p02.exfp` | 星陨·极 / 血煞·极 连续施法、冷却、pdset/pdget、effect 断言 | 55/55 |
| `fabao_liandan.exfp` | 本命法宝认主（attachment 境界 capture + 精血名称组件）+ 炼丹 | 34/34 |
| `lianqi_assert.exfp` | blockdata merge / capture block / container / menu 槽位同步 | 30/30 |
| `fixture_smoke.exfp` | fixture platform/arena/player、cleanup entities/blocks | 24/24 |

## 与 1.20.1 脚本的差异

1. **持久化数据键**：1.20.1 的 `ForgeData` 在 NeoForge 1.21 中为 `NeoForgeData`。
   本目录脚本已全部替换，如 `assert blocknbt 2 200 2 NeoForgeData.craftSuccess = 1`。
2. **实体属性 NBT**：1.21 使用 `attributes:[{id:"minecraft:generic.max_health",base:60000}]`
   （旧的 `Attributes:[{Name:"generic.max_health",Base:...}]` 会被忽略）。
3. **物品自定义名**：工具会兼容 1.20 的 `display:{Name:'{"text":"..."}'}` 写法，
   自动映射到 1.21 的 `minecraft:custom_name` 组件；其余 SNBT 进入 `minecraft:custom_data`。
4. **配方物品**：星陨·极 / 血煞·极的 1.21 配方材料分别改为 `fabaokuozhan:fabao19` / `fabao17`，
   精金类材料为 `xingchen_jin` / `yuehua_jin` / `longxue_jin` / `moyuan_jin`。
5. **capability → attachment**：`capture jj bot cap:IYvanchuxiuzhenData.jingjie` 仍然可用，
   内部改为遍历 NeoForge attachment registry（匹配 registry key / 数据类 / 接口名）。

## 运行

先启动开发服务器（RCON 端口 `rcon.port`，本工程默认 25578）：

```bash
./gradlew runServer
```

再运行：

```bash
bash _test/run_regression.sh
```
