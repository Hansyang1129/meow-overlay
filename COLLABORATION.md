# meow-overlay 协作边界与交接文档

> 建立时间：2026-12-21 17:05
> 目的：明确「内核侧」与「插件侧」的职责边界，避免互相越界、重复实现或接口漂移。
> 双方均须遵守本文；变更边界需指挥官确认后改本文。

---

## 1. 角色定义

| 角色 | 职责 | 可改文件 | 禁止改 |
|---|---|---|---|
| **内核侧**（另一路） | Java 内核、构建、mixin、网络层、入口、设置面板、插件自动安装 | `src/main/java/**`、`src/client/java/**`、`build.gradle`、`gradle.properties`、`settings.gradle`、`fabric.mod.json`、`*.mixins.json` | 任何 `.meow` 插件内容 |
| **插件侧**（我） | 内置插件 + 外置样例插件，纯 `.meow` JS | `src/main/resources/**/builtin/*.meow`、`meow-plugins/*.meow`、`run/meow-plugins/*.meow` | 任何 Java / 构建 / mixin / 元数据文件 |

**临时授权（2026-12-21 17:33 起，指挥官口头批准）**：
- 17:33 授权改 `OverlayScreen.java`（聊天界面壳）。
- 17:49 授权扩到服务端：`ChatProtocol` / `MeowOverlayServer` / `MeowNetwork` / `OverlayScreen` + 新增 `ChatDataStore` / `TpaStore`（均在 client/server 源集）。
- 仍不碰：构建文件 / mixin / 插件元数据 / `PluginApi` 等内核公共 API。

### 消息状态与已读回执（17:49 - 18:15）
- 本地 `ChatOutbox` 记发送状态：发送中 → 已发送（dm-echo 回执）→ 未读（离线留言）→ 已阅（read_ack 回执）。
- **状态权威存服务端** `ChatDataStore`：`chat-read.dat` 存 `sender|recipient|body`，服务端收到 `read` 后记录并转发 `read_ack` 给原发送者。
- 客户端打开私聊会话 → 对收到的消息发 `read`（按 target+body 去重）→ 原发送者气泡状态变「已阅」。
- 协议新增：`K_READ` / `K_READ_ACK`（ChatProtocol）。
- 快捷键残留修复：OverlayScreen 打开后延迟 2 tick 才聚焦输入框，避免 C+M 后晚按的键漏进输入框。

### 群聊全量（18:45 - 18:56，指挥官定「直接拉入 + 全做」）
- 协议新增：`group_msg`（extra=群|msgId|已读|总数）、`group_read`、`group_read_ack`、`group_mail`、`group_members(_req)`。
- 存储：`chat-groupmail.dat`（离线群留言）、`chat-groupreads.dat`（msgId→已读者）、`chat-groupsenders.dat`（msgId→发送者）。
- 服务端：群消息分配 msgId、在线发 `group_msg`、离线存 `group_mail`；登录补发群留言；已读聚合回执 `read/total`。
- 客户端：ChatOutbox 按 msgId 存已读统计；群会话打开发成员列表请求 + 自动回执；气泡下显示「3/5 已读」；标题栏显示成员行。
- 加入机制：**直接拉入**（`/invite` 不加确认），按指挥官决定。

**铁律**：
- 插件侧只用内核已暴露的 `meow.*` API；缺能力就提需求，不自己在 JS 里绕过。
- 内核侧不替插件实现业务逻辑（聊天分类、展示、命令语义）。
- 接口变更先改本文第 4 节，再改代码；双方以本文为准。

---

## 2. 当前状态（2026-12-21 17:05）

### 内核侧已完成
- manifest front-matter（`@id` / `@name` / `@version` / `@env` / `@depends` / `@priority`）
- `PluginManager`：内置 + 外置双来源、依赖 DFS 拓扑排序、故障隔离、热重载、enable/disable
- `PluginApi`：`isClient()` / `isServer()` / `env()` / `on` / `emit` / `bindCombo` / overlay API / `isEnabled` / `enable` / `disable`
- 外置源统一为根目录 `meow-plugins/*.meow`（`PluginSource.Directory`，客户端/服务端一致，热重载无需重启）；`config/meow-overlay/install.json` 声明插件，启动异步补拉缺失文件（`PluginInstaller` + `PluginSources` 三源/sha256）
- 设置面板（`SettingsScreen`）+ 全屏/窗口（`DisplayConfig`）+ 内核级 C+M 热键（`bindCore`）
- 客户端 mixin：`KeyboardMixin` / `ChatHudMixin`（`chat:receive` → 纯文本）/ `ClientTickMixin`

### 插件侧已完成
- `src/main/resources/assets/meow-overlay/builtin/better-chat.meow` v0.2.0（4494B）
  - 二合一：`meow.isClient()` 分支
  - 客户端：聊天分类（SYS / DM / 群聊 / @提及）+ 时间戳 + 着色；普通聊天默认不显示（避免与 chat-mirror 重复）
  - 组合键：C+1 统计 / C+2 show-all / C+3 清屏
  - 服务端：`core:ready` 日志，`chat:request` 预留钩子
  - 网络事件 `chat:deliver` / `chat:request` 已订阅，内核 emit 即生效
- 外置样例：`meow-plugins/chat.meow`（chat-mirror，depends better-chat）、`browser.meow`

---

## 3. 内核侧待办（他要干的事）

按优先级排序。**P0 已于 2026-12-21 17:22 完成**，见本节末尾完成记录。

### P0 — 双端入口 + 网络层 ✅ 已完成（17:09 - 17:22）
1. ✅ `fabric.mod.json`：`environment: "*"` + `server` entrypoint。
2. ✅ `ChatProtocol`（common）：C2S `kind|target|text`，S2C `kind|from|text|extra`，`\u001f` 分隔。
3. ✅ `MeowNetwork`（client）：S2C 接收器 → `chat:deliver`；`request()` 发 C2S。
4. ✅ `MeowOverlayServer`（server 入口）：C2S 接收器 → `chat:request` + 路由（dm/g/join/leave/groups）。
5. ✅ `ChatSendMixin`（client）：拦截 `/dm /msg /g /join /leave /groups` 发 C2S（**方式 A**）。
   - 方式 B（`chat:command` 可取消事件）未采用，插件侧无需解析命令。
6. ✅ `PluginApi.addLine(String, double)`：GraalJS 颜色字面量 double→int 兼容。

### P1 — 构建产物修复 ✅ 已完成（17:26）
- 正式 jar 现 **68120B**（原 261B），含 classes + `assets/meow-overlay/builtin/better-chat.meow`（4608B）+ index.txt + mixins。

### P2 — 多语言（i18n）
- 指挥官 2026-12-21 01:27 点名，尚未做。设置面板 / 插件展示文案需可国际化。

### P3 — 浏览器后端
- 当前 browser 插件是占位；真后端（WebView2 / WebKitGTK / 外链兜底）待内核或平台插件支持。

---

## 4. API 契约（接口定义，双方以本文为准）

### 4.1 事件

| 事件 | 方向 | 参数 | 说明 |
|---|---|---|---|
| `core:ready` | 内核 → 插件 | 无 | 插件初始化完成后发 |
| `chat:receive` | 内核 → 插件 | `(plainText: string)` | 已有，`ChatHudMixin` 发，纯文本 |
| `chat:deliver` | 内核 → 插件 | `(kind, from, text, extra)` | **待实现**。客户端收到 S2C 后发 |
| `chat:request` | 内核 → 插件 | `(kind, from, target, text)` | **待实现**。服务端收到 C2S 后发 |
| `chat:command` | 内核 → 插件 | `(rawText: string)` | **可选**（方式 B）。需可取消事件 |

### 4.2 `kind` 取值

| kind | 含义 | `from` | `extra` |
|---|---|---|---|
| `dm` | 私聊送达 | 发送者名 | 空 |
| `dm-echo` | 私聊回执给发送者 | 接收者名 | 空 |
| `group` | 群聊送达 | 发送者名 | 频道名 |
| `system` | 系统回执 | 空 | 空 |

### 4.3 命令语义

| 命令 | kind | target | text |
|---|---|---|---|
| `/dm <player> <text>` | `dm` | 玩家名 | 消息 |
| `/g <group> <text>` | `group` | 频道名 | 消息 |
| `/join <group>` | `join` | 频道名 | 空 |
| `/leave <group>` | `leave` | 频道名 | 空 |
| `/groups` | `groups` | 空 | 空 |

### 4.4 插件侧已订阅的事件（内核必须按此签名 emit）
- `chat:deliver(kind, from, text, extra)` — 客户端展示已实现
- `chat:request(kind, from, target, text)` — 服务端日志已实现

---

## 5. 插件侧待办

1. ✅ 命令由内核 `ChatSendMixin` 拦截（方式 A），插件无需解析；已把命令用法写进 `core:ready` 提示。
2. ✅ `chat:deliver` 展示已接线（dm / dm-echo / group / system），内核 emit 即生效。
3. 群聊成员列表 / 在线玩家补全（需内核提供 `meow.players()` 或类似查询 API）。
4. i18n 文案（与内核 P2 同步）。

---

## 6. 变更规则

- 新增 API：先改本文第 4 节 → 内核实现 → 插件使用。
- 改动本文：需指挥官确认。
- 越界改动：发现即回滚，不合并。

## 测试流程约定（2026-12-23）
- 每次写完功能后，拉起**两个不同账号的客户端实例，连同一世界/服务端**，供指挥官实测。
- 启动方式：
  - `bash ./gradlew runServer --no-daemon`（后台，专用服务端）
  - `bash ./gradlew runClient -Pmeow.user=Player899 -Pmeow.runDir=runA -Pmeow.quickPlay=multiplayer:localhost:25565 --no-daemon`
  - `bash ./gradlew runClient -Pmeow.user=Player698 -Pmeow.runDir=runB -Pmeow.quickPlay=multiplayer:localhost:25565 --no-daemon`
  - 两客户端必须不同 `runDir`，否则 `run/.fabric/processedMods` 文件锁冲突。
  - 论坛配置：`run/config/meow-overlay/forum-permission.dat`（`all`/`op`）、`forum-categories.dat`（`中文|English` 每行，默认含「建议 / Suggestion」）。
- 账号从现有 usercache 里选（Player899 / Player698 / Player180 / Player232 等），不新建 PlayerXXX。
- 论坛发帖权限：`run/config/meow-overlay/forum-permission.dat`，`all`（默认，谁都能发）或 `op`（仅 OP）。
