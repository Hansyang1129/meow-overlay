# Meow Overlay

Minecraft 1.20.1 Fabric 客户端叠加层 mod：内置 GraalJS 插件系统 + 双端聊天/论坛/功能三视图。

## 环境

| 项 | 版本 |
|---|---|
| Minecraft | 1.20.1 |
| Fabric Loader | 0.16.13 |
| Fabric API | 0.92.0+1.20.1 |
| Java | >= 17 |

## 功能

### 聊天（默认视图）
- 会话列表按最近消息排序，「全局聊天」「系统通知」置顶
- 私聊选人（在线/离线、离线留言、上线未读提示）、群聊（公开/限制/私密三级，创建者审批、成员管理、群类型切换）
- 消息气泡、皮肤头像、已发送/未读/已阅状态、tpa 传送请求确认
- 聊天历史服务端持久化（`chat-history.dat`），原版聊天框仅提示「您有新的消息。」/「您有消息未读。」

### 论坛
- 分类与排序（最新/最热），分类由服务端双语配置
- 发帖（表单内标题 + 多行正文）、帖子详情、评论/回复
- 发帖权限服务端可配「所有人 / 仅 OP」；帖子与评论服务端广播同步

### 功能（可扩展注册入口）
- 左侧功能列表 + 右侧绘制区，通过 `OverlayFeature` / `FeatureRegistry` 注册新功能
- 内置「审核」：待审核列表、通过/驳回、状态筛选、详情查看（业务规则预留）

### 插件
- 内置插件位于 jar 内 `assets/meow-overlay/builtin/`；外置插件统一位于游戏根目录 `meow-plugins/*.meow`（客户端/服务端一致，支持热重载，无需重启游戏）
- 自动安装：在 `config/meow-overlay/install.json` 的 `plugins` 数组中声明插件，启动时若 `meow-plugins/` 中已存在对应文件则跳过，缺失则自动下载并校验 `sha256`；支持插件 id（走索引）或自包含 `{id, file, url, sha256}` 条目，见 [`config/meow-overlay/install.example.json`](config/meow-overlay/install.example.json)
- manifest 注释头：`@id` / `@env` / `@priority` / `@depends`；`meow.isClient()` / `meow.isServer()` 分支
- 外置插件索引见 [`plugin/`](plugin/)：**一个 `<插件名>.json` 对应一个独立插件仓库**，只存元数据（仓库地址、介绍、版本、sha256），不放插件代码；本地自定义索引可放 `config/meow-overlay/plugin/`
- 下载器默认三源回退：`github.com` → `gh-proxy.org` → `gh-proxy.com`，并校验 `sha256`；`.zip` 发布包自动解出 `meow/*.meow` 到 `meow-plugins/`
- 新增插件：复制 `plugin/example.json` 改名并填写，提 PR 即可（只审元数据，不审代码）

## 界面截图

| 聊天 | 论坛 |
|---|---|
| ![聊天](docs/images/chat.png) | ![论坛](docs/images/forum.png) |

| 帖子详情 | 功能 / 审核 |
|---|---|
| ![帖子详情](docs/images/forum-detail.png) | ![功能审核](docs/images/features-review.png) |

## 安装

同一个 jar 同时放客户端 `mods/` 和服务端 `mods/`。

首次启动后生成配置文件（位于 `config/meow-overlay/`）：

| 文件 | 说明 |
|---|---|
| `forum-permission.dat` | `all`（默认，谁都能发帖）或 `op`（仅 OP） |
| `forum-categories.dat` | 每行 `中文\|English`，默认含「建议 / Suggestion」 |
| `chat-*.dat` | 群成员、类型、离线留言、已读、聊天历史等服务端数据 |
| `plugins.json` | 插件启停状态 |
| `install.json` | 声明需要自动补拉的插件（已存在则不动） |

## 快捷键

| 键 | 功能 |
|---|---|
| `C + M` | 打开/关闭叠加层 |
| `C + 1 / 2 / 3` | 统计 / 显示所有消息 / 清屏（由 better-chat 插件提供） |

## 构建

```bash
./gradlew build
```

产物：`build/libs/meow-overlay-0.1.3+1.20.1.jar`

## 双实例测试

服务端 + 两个不同账号客户端（独立 runDir，避免文件锁冲突）：

```bash
./gradlew runServer --no-daemon
./gradlew runClient -Pmeow.user=Player899 -Pmeow.runDir=runA -Pmeow.quickPlay=multiplayer:localhost:25565 --no-daemon
./gradlew runClient -Pmeow.user=Player698 -Pmeow.runDir=runB -Pmeow.quickPlay=multiplayer:localhost:25565 --no-daemon
```

服务端 `server.properties` 需 `online-mode=false`，`eula.txt` 需 `eula=true`。

## 许可

MITNC-1.1（MIT + No Capture License，见 [`LICENSE`](LICENSE)；SPDX: `LicenseRef-MITNC-1.1`）

## 协作边界

见 [COLLABORATION.md](COLLABORATION.md)。
