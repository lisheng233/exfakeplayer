# 武道（Wudao）联调示例

`wudao` 是一个 1.21.1 / NeoForge 的修行模组（1.20.1 Forge 分支同样可用）。
其玩家数据保存在附加数据 `wudao:player_data`（1.20.1 为 Forge Capability `PlayerWudaoData`）中，
并提供 `/wudao` 命令查询与调整境界、修为、劲气。

| 脚本 | 说明 | 断言数 |
| --- | --- | --- |
| `wudao_smoke.exfp` | 重置角色 → `cap:PlayerWudaoData.realmStage` 读初始阶位 → `/wudao realm set 10` → 断言阶位与劲气 → `/wudao cultivation set 120.5` 读回 → 假人执行 `/wudao info` 并断言反馈 → OP 后用 `/wudao validate` 校验 → dump | 20 |
| `wudao_boss.exfp` | 假人 OP 后执行 `/wudao boss spawn` → 断言 `@e[type=wudao:boss]` 存在且血量 > 0 → 清理 | 10 |

运行方式：把 `wudao` 模组与本框架一起放入开发服务端的 `mods/`，将两个脚本复制到
`<serverDir>/exfakeplayer/scripts/` 后执行：

```bash
RCON_PORT=25578 node _test/run_suite.cjs wudao_smoke.exfp wudao_boss.exfp
```

两个脚本在 1.21.1（NeoForge 21.1.249 + wudao 0.2.0fix）与 1.20.1（Forge 47.4.16 + wudao 0.2.0）上均全部通过。
注意：假玩家默认客户端语言为 `en_us`，`/wudao info` 的翻译反馈为英文（Realm / Cultivation / Jin Qi），
脚本按英文文本断言；也可直接断言 `cap:PlayerWudaoData.*` 的数值，不受语言影响。
