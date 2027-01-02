<div align="center">

# MultiYggdrasil

[![GitHub Release](https://img.shields.io/github/release/QiuShui1012/MultiYggdrasil.svg)](https://github.com/QiuShui1012/MultiYggdrasil/releases/)
[![Github License](https://img.shields.io/github/license/QiuShui1012/MultiYggdrasil)](https://github.com/QiuShui1012/MultiYggdrasil/blob/neoforge/LICENSE.txt)
[![QQ Group](https://img.shields.io/badge/QQ%20group-108917413-yellow)](https://qm.qq.com/q/XJGuYx9W6u)

**简体中文** | [English](README.en.md)

</div>

## 概述

MultiYggdrasil 是一个运行于 Forge | Fabric | NeoForge 的模组。  
它允许您设置多个Yggdrasil API来源，包括正版和其它外置登录。  
配置设计参考了[MultiLogin](https://github.com/CaaMoe/MultiLogin)，部分代码来自[authlib-injector](https://github.com/yushijinhun/authlib-injector/)，遵循APGL-3.0版权。  
~~缝合怪~~

## 安装

与其它大部分模组一致，仅需三步：
1. 从 [CurseForge](https://curseforge.com/minecraft/mc-mods/multiyggdrasil) | [Modrinth](https://modrinth.com/mod/multiyggdrasil/) 下载模组
2. 放入 `/mods` 文件夹
3. 启动游戏

## 配置

服务端启动时读取 `config/multiyggdrasil.ini`，修改后重启生效。首次启动时，如果只有旧文件 `config/multi-yggdrasil.toml`，模组会将其原样复制到新路径并保留旧文件；两个文件都不存在时生成默认配置。保存世界和关闭服务器时不会改写配置。

### 登录来源标识

专用服务器默认隐藏登录来源。将以下独立服务端配置中的 `show_login_source` 改为 `true`，重启后玩家即可在 Tab 列表和聊天发送者名称前看到 `[LittleSkin]` 等标识，客户端无需安装本模组。

- Fabric：`config/multiyggdrasil-server.toml`，服务端通过原版玩家列表和聊天包同步显示结果。
- Forge：`<世界目录>/serverconfig/multiyggdrasil-server.toml`，由 Forge 加载和同步 `SERVER` 配置。

标识取自本次 `hasJoined` 认证成功的配置节名称，可使用中文。玩家的 UUID、登录名、头顶名称、队伍及消息正文保持原样。服务端只在本地记录认证来源，普通档案查询和外部提供的同名属性不会产生标识。

登录标识参考 [Jvluoyeah/MultiYggdrasil](https://github.com/Jvluoyeah/MultiYggdrasil/tree/160d78f9553acad800441defbda10a29c358e7c0)。服务端布尔配置移植自 [AnvilLib](https://github.com/Anvil-Dev/AnvilLib/tree/releases/26.3/module.config)，Copyright (c) 2024 Gugle，适用 [MIT 许可](LICENSE_AnvilLib)。

### 客户端外置皮肤

观看者在客户端安装模组，并在本机 `config/multiyggdrasil.ini` 中按下方格式配置可信的 `BLESSING_SKIN` 节。新旧配置都不存在时使用内置的 LittleSkin 和 ElyBy；配置读取失败时停用额外信任。修改后重启客户端。

原版安全纹理校验未通过时，客户端才会在皮肤加载线程读取本地来源的 HTTPS 元数据，并拒绝重定向。纹理必须带有有效签名，且所有纹理地址都必须属于同一签名源声明的 `skinDomains`。服务器下发的属性无法增加可信来源。该功能参考 [Jvluoyeah 的客户端实现](https://github.com/Jvluoyeah/MultiYggdrasil/blob/160d78f9553acad800441defbda10a29c358e7c0/src/main/java/com/qiushui1012/mod/multiyggdrasil/client/ClientTextureTrust.java)。

### 认证源

```ini
[SomeRandomMirror]                     # *来源名称，启用标识时对玩家可见
type = OFFICIAL                        # *类型，目前支持“OFFICIAL”和“BLESSING_SKIN”
authHost = https://a.random.mirror     # “OFFICIAL”类型的特定值，需求见下表
accountsHost = https://a.random.mirror # “OFFICIAL”类型的特定值，需求见下表
sessionHost = https://a.random.mirror  # “OFFICIAL”类型的特定值，需求见下表
servicesHost = https://a.random.mirror # “OFFICIAL”类型的特定值，需求见下表
profilesHost = https://a.random.mirror # “OFFICIAL”类型的特定值，需求见下表
ordinal = 0                            # *序号，决定了该来源的使用顺序

[MojangOfficial]
type = OFFICIAL                        # “OFFICIAL”类型可以没有Host属性值，此时会使用官方API
ordinal = 1

[LittleSkin]
type = BLESSING_SKIN                   # ↙ *“BLESSING_SKIN”类型的特定值
apiRoot = https://littleskin.cn/api/yggdrasil/  
ordinal = 2
```

“OFFICIAL”类型的特定值的必需与否与MC版本有关，详见下表：

| authlib       | Minecraft      | authHost | accountsHost | sessionHost | servicesHost | profilesHost |
|:--------------|:---------------|:--------:|:------------:|:-----------:|:------------:|:------------:|
| 1.5.25~1.6.25 | 1.14.4~1.16.3  |    ✅     |      ✅       |      ✅      |      ❌       |      ❌       |
| 2.1.28~4.0.43 | 1.16.4~1.20.1  |    ✅     |      ✅       |      ✅      |      ✅       |      ❌       |
| 5.0.47        | 1.20.2         |    ❌     |      ✅       |      ✅      |      ✅       |      ❌       |
| 6.0.52~6.0.58 | 1.20.3~1.21.8  |    ❌     |      ❌       |      ✅      |      ✅       |      ❌       |
| 7.0.61        | 1.21.9~1.21.11 |    ❌     |      ❌       |      ✅      |      ✅       |      ✅       |


## 名字查重与离线 UUID（本分支新增）

本分支的登录行为与 MultiLogin 的 `nameCorrect: true` + `initUUID: OFFLINE` 对齐：

- 玩家通过任一认证源验证后，若登录名已被其他账户占用（不区分大小写），按 MultiLogin 的规则在末尾追加/递增数字：`Steve` → `Steve1` → `Steve2` … `Steve9` → `Steve10`（首字符数字从 1 开始，空名字得到 `1`）。
- 游戏内 UUID 取最终名字的离线 UUID：`UUID.nameUUIDFromBytes(("OfflinePlayer:" + 名字).getBytes(UTF_8))`。
- 账户与最终名字、UUID 的对应关系保存在 `config/multiyggdrasil-profiles.json`（可用系统属性 `-Dmultiyggdrasil.profileFile=<路径>` 改位置）。同一账户再次登录始终得到相同身份；删除该文件等于清空已分配的名字。请把它和世界一起备份。
- 不要随意重命名 `config/multiyggdrasil.ini` 里的认证源配置节名称：登记表以配置节名区分来源，改名会被当成新账户而触发重名追加。
- 已知坑：`nameCorrect` 只检查本登记表里的账户，且不会检查正版/外置源上是否已存在同名在线档案；登录名已满 16 字符时追加数字可能超过原版名字长度限制。

## UUID 手动重映射（本分支新增）

启用 MultiLogin 之前就进过服的玩家，旧数据（`world/playerdata/<旧UUID>.dat`、进度、统计等）可能不是按离线 UUID 保存的。可在 `config/multiyggdrasil-uuid-remap.json`（与 `multiyggdrasil-profiles.json` 同目录，可用 `-Dmultiyggdrasil.remapFile=<路径>` 改位置）中手动把游戏内 UUID 改回旧 UUID：

```json
{
  "Steve": "069a79f4-44e9-4726-a5be-fca90e38aaf5",
  "11111111-2222-3333-4444-555555555555": "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
  "Official|00000000-0000-0000-0000-00000000000a": "cccccccc-dddd-eeee-ffff-000000000000"
}
```

- 规则键（不区分大小写）按以下顺序匹配：最终名字 → 登录名（仅首次分配时）→ 当前/默认离线 UUID → `来源配置节名|认证账户UUID`。
- 新玩家首次登录时直接采用规则指定的 UUID；已有玩家（已写入 `multiyggdrasil-profiles.json`）在规则文件改动后的下一次有人登录时自动更新，无需重启服务端。
- 每个规则只应用一次：应用的 UUID 会写回 `multiyggdrasil-profiles.json`，之后删掉规则或删掉重映射文件都不会退回离线 UUID（要改回请再写一条指向新目标的规则）。
- 若目标 UUID 已被另一个账户占用，该条规则会被忽略并打印 WARN，该玩家保持原 UUID；非法 JSON 或非法 UUID 条目同样被忽略，并保留上一份有效规则。
- 重映射只改变登录后的游戏内 UUID，不会自动改名或移动玩家数据文件：目标 UUID 是玩家的旧 UUID 时服务端会直接读取旧数据；如果玩家在改 UUID 之前已经用新 UUID 进过服生成了新数据，需要自行合并/替换 `world/playerdata/` 等按 UUID 命名的文件。操作前建议备份 `world` 和 `config/multiyggdrasil-profiles.json`。

## 认证源故障容错（本分支新增）

- 启动时为每个 `BLESSING_SKIN` 源抓取公钥元数据；若某个源失败（如 HTTPS 证书过期、域名不可达、返回内容异常），现在只打印 WARN 并跳过该源的公钥，服务端照常启动。
- 故障源在恢复前无法为该源玩家完成登录校验（日志 `Failed to verify property signature`），其他认证源不受影响；证书续期或源恢复后重启服务端即可自动恢复。
- 上游行为是重试 5 次后抛 `IllegalStateException` 导致整个服务端崩溃，现已改为容错。

## 登录超时与已知来源优先（本分支新增）

- 单次请求超时由 15 秒缩短为连接 3 秒、读取 5 秒，避免个别不可达的认证源长时间拖住登录；可用 JVM 参数 `-Dmultiyggdrasil.connectTimeoutMs=<毫秒>`、`-Dmultiyggdrasil.readTimeoutMs=<毫秒>` 覆盖。
- 服务端登录校验（`hasJoined`）不再每次都按配置顺序从第一个源轮询：先询问 `multiyggdrasil-profiles.json` 里该玩家此前认证成功的来源，命中即返回；该来源拒绝或不可用时再按配置顺序回退询问其余来源，不影响换源或迁移玩家。
- 登记表新增保存玩家的原始登录名，重名被追加数字改名的账户也能用登录名找回来源；旧版登记表无需手动改动，玩家下次登录时会自动补写。

## 版本支持情况
|   Minecraft    | Forge | Fabric | NeoForge |
|:--------------:|:-----:|:------:|:--------:|
|    1.14.4-     |   ❌   |   ❌    |    ❌     |
| 1.14.4~1.20.1  |   ✅   |   ✅    |    ❌     |
| 1.20.1~1.20.6  |   ✅   |   ✅    |    ✅     |
| 1.21.1~1.21.11 |   ❌   |   ✅    |    ✅     |

