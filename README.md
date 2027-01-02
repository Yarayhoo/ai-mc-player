# AutoPilot — 完全接管玩家游玩的 Minecraft 模组（Fabric / Minecraft 26.3）

[![Minecraft](https://img.shields.io/badge/Minecraft-26.3-3c8527?style=flat-square)](https://www.minecraft.net)
[![Fabric API](https://img.shields.io/badge/Fabric_API-0.170.0%2B26.3-c7a54a?style=flat-square)](https://modrinth.com/mod/fabric-api)
[![Java](https://img.shields.io/badge/Java-25-e76f00?style=flat-square)](https://adoptium.net)
[![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)](LICENSE)

一个能「完全接管玩家游玩」的客户端模组：由 AI 大模型（OpenAI 兼容 API）做高层决策，配合异步寻路、三层大脑状态机、安全护栏与底层动作控制器，自动完成移动、挖掘、放置、右键交互、战斗、进食等操作。**不联网也能玩**——内置的 `OfflineAgent`（FSM + 目标栈）和增量学习系统（多臂老虎机 + Q 表 + 空间记忆）让模组在无 LLM 时同样能采集、建造、生存。

> 版本：`0.6.4`（在 `autopilot-0.2.6.jar` 基础上重构：0.3.0 三层大脑 → 0.4.0 寻路增强 + 内置学习 AI → 0.5.0 发布 → 0.6.0 二维高度图 + 观察学习 → 0.6.1 距离场导航 + Token 削减 → 0.6.2 寻路修复 + 策略网络 + token 监测 → 0.6.3 左键/背包 + token 常驻 → 0.6.4 候选生成+选择（grounding 治幻觉））
> 目标：Minecraft **26.3** · Fabric Loader **0.20.1** · Fabric API **0.170.0+26.3** · **Java 25**

---

## 快速开始（下载即用）

1. **环境**：安装 Minecraft **26.3** + Fabric Loader **0.20.1** + [Fabric API](https://modrinth.com/mod/fabric-api) `0.170.0+26.3`（Java 25 运行环境）。
2. **下载**：前往本仓库 [Releases](../../releases) 下载 `autopilot-0.6.4.jar`，放入游戏目录 `mods/` 文件夹。
3. **使用**：进入游戏（单人世界）后输入 `/autopilot` 查看全部命令；`/autopilot ai on 挖点木头` 即可让 AI 接管。
4. **可选配置**：接入 OpenAI 兼容 API（见下文「使用」），通过 `config/autopilot.json` 或 `/autopilot` 命令配置；不接 LLM 也能用内置离线智能体。

---

## 一、本次重构解决了什么

### 🔴 架构层
- **距离场导航**：`FlowField` 从目标反向 BFS 给全场每个可走格算「到目标距离」，路径沿距离下降走，天然绕障；目标不可达自动降级到最近可达点。
- **异步计算**：`AsyncPathfinder` 在主线程捕获多层高度图快照，后台单线程算距离场（带时间预算），不阻塞渲染线程掉帧。
- **贪心降级**：距离场未就绪/卡住时退化为「朝目标走 + 障碍侧向滑移」。
- **三层大脑**：目标层（`AiAgent` 定大目标）→ 计划层（`BrainController` 事件检测 + 规则反射 + 步骤排序）→ 技能层（`Task`/控制器）。LLM 只在关键节点介入。

### 🟠 AI 工程层
- **结构化输出校验**：`SchemaValidator` 校验坐标越界/空气方块/超距/槽位越界，非法参数反馈回 LLM **自动重试**（`aiMaxRetries`）。
- **结构化 JSON 观测**：`ObservationBuilder` 输出 JSON 而非纯文本，省 token。
- **摘要式长记忆**：`MemorySummarizer` 把历史压缩成「已做过什么 / 资源在哪」。
- **ReAct 反思**：无动作的「思考」结果触发有界续推（`aiReActMaxTurns`）。
- **SSE 流式**：`AiClient` 支持流式，失败回退非流式（v0.6.1 起去掉 function-calling，直接输出计划 JSON）。
- **指数退避 + 降级**：连续失败不再「5 次直接关闭」，而是指数退避 + 切换备选模型 + 本地规则反射兜底。

### 🟡 安全层
- **安全护栏**：`SafetyGuardrails` 禁止进入岩浆/虚空、受保护方块白名单（`ProtectedBlocks`）、低血量撤退反射；寻路把岩浆视为不可通行。
- **人工紧急接管**：AI 控制中打开任意界面（Esc 暂停/背包/聊天）即交还控制；另有 `F10` 紧急停止键。
- **世界切换重置**：`AutopilotSession` 检测世界/维度切换后重置任务队列、AI 历史、计划、安全登记。
- **交互保护**：`InteractionController` 所有 `MultiPlayerGameMode` 调用加判空 + 死亡/无权限 + 冷却延迟保护。

### 🟢 工程化
- **配置即文件**：全部字段集中在 `config/autopilot.json`，`/autopilot reload` 热更新即时生效，无需 GUI（v0.6.0 起移除图形面板与常驻 HUD）。
- **调试走聊天栏**：`/autopilot debug` 输出诊断信息，不占屏幕。
- **API Key 加密**：`ConfigStore` 用 AES-GCM（密钥派生自本机用户名）加密 Key，失败自动回退明文。

### ➕ 新增右键交互
`interactBlock`（指定面 + 潜行）、`useItemOnEntity`（右键实体：喂食/交易/装鞍）、`dropItem`（丢弃）、`swapHands`（交换双手）、`holdUse`（持续使用：进食/拉弓）、`sneak`（潜行）。

### 🔧 寻路增强（v0.4.0）
- **岩浆/仙人掌不可站**：`WorldView.isHazardous` 让脚下是岩浆/仙人掌的位置判为不可站，挡掉大量「走进岩浆」的路径。
- **视线校验**：移动前对 waypoint 做 `clip()` 射线检测，被挡立即重寻，不必等卡住脱困慢悠悠自救。
- **推进失败计数**：`Path.follow` 用「连续 N tick 无法靠近即强制推进」替代固定 0.3 格阈值，不再在单个点前死等。
- **贪心侧向滑移**：无完整路径时「朝目标走一格 + 障碍侧向滑移（沿墙走）」，不直线硬撞。
- **路径重验证**：每 N tick 抽样校验前方 waypoint 是否仍可通行；世界切换自动 reset。

### 🗺️ 二维高度图寻路（v0.6.0，重写而非打补丁）
- **二维高度图**：`SnapshotWorldView` 从 3D 立方体改为 `short[97][97]` 高度图 + `byte[97][97]` 顶部障碍，`isStandable` 变成 O(1) 数组访问，内存 91 万 → 1 万格，快 1~2 个数量级。
- **有状态沿墙走**：贪心降级记录「绕行方向 + 已沿墙格数」的滑移状态机，持续沿墙直到绕过，而非每 tick 重新试探。
- **分段目标**：目标超出快照半径时先取半径内中间点作子目标逐段推进，避免为够不着的远目标反复做整张快照。
- **可达性判定 + 拐角 steering**：`manhattan<=2` 换成「视线可见 + 距离<3」；clip/verify 从「每 tick」改为「路径点切换时」才做，杜绝切角并大幅降低开销。

### 🧠 内置学习 AI（v0.4.0，无 LLM 也能玩）
- **经验采集**：任务成败、掉血/坠落、采集资源、卡住次数等作为奖励信号。
- **多臂老虎机**：学「这种地形下左绕 vs 右绕哪个更常脱困」，反哺寻路绕障方向。
- **情境→动作 Q 表**：按（血量/威胁/饥饿/时间/地形）学「何时进攻/撤退/进食/躲避」。
- **空间记忆**：危险区（岩浆/悬崖/刷怪点）、资源点、已探索区块持久化，避免反复踩坑。
- **反哺**：绕行方向/进食/战斗偏好写回 `BrainController`；有网时经验摘要注入 LLM prompt。
- **离线脚本智能体**：`OfflineAgent` 用完整 FSM + 目标栈（生存 > 采集 > 建造 > 探索），不联网也能完成采集/建造/生存闭环。

### 👀 观察学习（v0.6.0）
- **演示录制**：`DemonstrationRecorder` 观察模式下每 tick 读玩家输入（前进/侧移/跳/潜行/疾跑 + 攻击/使用），连同情境记成 (s, a) 演示元组。
- **动作映射 + 监督更新**：把连续输入离散化到 `QTable.Action`（移动+攻击→ATTACK、背向敌对→FLEE、进食→EAT、挖掘→MINE、潜行→HIDE、游走→EXPLORE），以「示范奖励」注入 Q 表；绕障方向直接计入老虎机。
- **观察模式**：`/autopilot watch`，玩家正常玩、模组静默学习，退出时持久化到 `autopilot-learning.json`——越玩越贴近玩家打法。

### 🧭 距离场导航（v0.6.1，替代 A*）
- **多层高度图**：每列存最多 4 层可站面（脚部 y），洞穴/桥/树冠下/多层建筑不再被压平；扫描窗口上下放宽。
- **全场距离场**：从目标反向 BFS 给每个可走格算「到目标距离」，路径沿距离下降走，天然绕开障碍，不再两点一线。
- **不可达自动降级**：目标不可达时自动走向全场最近可达点并明确上报「不可达 + 最近点在哪」。
- **步差放宽**：跳上 1 格 + 走下带坠落惩罚（最多下 3 格），不再被 2 格小台阶卡死。

### 💰 Token 削减（v0.6.1）
- **去 function-calling**：17 个工具 schema 不再随请求下发（省约 2000 token/次），LLM 直接输出结构化计划 JSON，由 `PlanParser` 解析。
- **观测摘要化**：`nearbyBlocks` 全量 dump 改为「脚下地形 + 最近 3~5 个 POI 分类标签」，详细地形留在本地。
- **历史瘦身**：assistant 消息只存计划摘要，不堆完整观测 JSON。
- **彻底事件化**：删除 6 秒空闲兜底，LLM 只在目标变更/计划耗尽/濒死三件事上被调。

### 🐛 寻路修复 + 调试（v0.6.2）
- **修复 BFS 方向**：距离场反向 BFS 的 `reachable` 参数方向写反（跳上 1 格 vs 走下 3 格不对称），导致距离场系统性算错、玩家走到死胡同后静默不动——已修正。
- **同层绕路防御**：`nextStep` 在「严格下降无路」时允许同层绕路，杜绝卡死。
- **卡住不再静默**：`Navigator` 卡住时返回目标点交给 StuckRecovery 接管，并超时重置距离场重算。
- **错误定位**：`DebugMonitor` 汇聚寻路/AI/token/任务四路状态，`/autopilot debug` 输出「到底哪里出错」，AI API 错误（HTTP/解析失败）也透传到诊断栏。

### 🧠 策略网络 + token 监测（v0.6.2）
- **小型策略网络**：`PolicyNetwork`（两层 MLP，几百参数，无 GPU）读连续情境特征（血量/饥饿/威胁/昼夜/手持/脚下危险）输出各动作 Q 值，用示范 + 奖励在线训练，推理毫秒级、零 token。
- **token 监测**：`AiClient` 从响应 `usage` 字段累计 prompt/completion/total tokens，`/autopilot tokens` 在游戏内查看消耗。

### 🖱️ 左键/背包 + token 常驻显示（v0.6.3）
- **补全动作**：新增 `attack`（左键攻击准星实体 / 挖掘准星方块）与 `openInventory`（打开背包）两个计划动作，AI 不再「无法左键、打不开背包」。
- **token 常驻显示**：轻量 HUD 常驻显示 AI 开关 + token 消耗，`F9` 快捷键开关（`hudTokenEnabled` 配置项）。

### 🎯 候选生成 + 选择（v0.6.4，治幻觉）
- **候选生成器（Grounder）**：模组扫描世界，枚举可达动作候选（挖哪/去哪/打谁），每项带 id + 真实坐标 + 真实类型 + 距离。
- **LLM 只选 id**：输出空间锁死为 `{"pick":[id,...]}`，坐标与动作由模组候选表回填，想幻觉都没地方写坐标。
- **结果回填**：任务执行后把「上次执行结果」喂回 LLM，纠正认知、下次选得准。
- **token 收益**：候选菜单紧凑，LLM 输出十几个 token，比整份计划 JSON 更省。

---

## 二、构建

**前置：JDK 25 + Gradle 9.9.4**（Minecraft 26.3 类文件为 Java 25 字节码，javac 17 无法读取）。本仓库已实测编译通过（`BUILD SUCCESSFUL`）。

关键配置（已在 `build.gradle` 配好）：
- 插件：`net.fabricmc.fabric-loom` **1.20.2**（未混淆版本专用，MC 26.1+；旧 `fabric-loom` 只支持混淆版本）
- 依赖：未混淆版本**无需 mappings**，mod 依赖直接用 `implementation`

```bash
# 设置 Java 25（Windows 实际路径，按你的环境调整）
export JAVA_HOME="C:/Users/Fzy/AppData/Local/Packages/Microsoft.4297127D64EC6_8wekyb3d8bbwe/LocalCache/Local/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon"

# 编译（Gradle 装在 D:\gradle\gradle-9.9.4，可按需调整）
"/d/gradle/gradle-9.9.4/bin/gradle.bat" build --no-daemon

# 产物：build/libs/autopilot-0.6.4.jar，放入 mods/ 即可
```

> 注：Minecraft 26.1 起 Mojang 停止混淆，26.3 用官方类名直接编译（无需 remap/mappings）。
> Gradle 发行版可从腾讯云镜像下载：`https://mirrors.cloud.tencent.com/gradle/gradle-9.9.4-bin.zip`

---

## 三、使用

| 命令 | 说明 |
| --- | --- |
| `/autopilot on/off/toggle` | 开关接管 |
| `/autopilot status` | 状态 |
| `/autopilot stop` | 停止并清空队列 |
| `/autopilot watch [on/off]` | 观察模式（正常游玩，模组静默学习） |
| `/autopilot reload` | 从磁盘重载配置 |
| `/autopilot debug` | 输出诊断信息到聊天栏（寻路/AI/token/任务） |
| `/autopilot tokens` | 查看 token 消耗 |
| `/autopilot goto <x> <y> <z>` | 移动 |
| `/autopilot mine` | 挖掘准星方块 |
| `/autopilot interact <x> <y> <z> <face>` | 右键指定面 |
| `/autopilot useEntity <type>` | 右键实体 |
| `/autopilot drop` | 丢弃手持物品 |
| `/autopilot ai on [目标]` | 开启 AI 接管（可带自然语言目标） |
| `/autopilot ai goal/key/base/model` | AI 参数 |

**键位**：`F9` 切换 token 显示，`F10` 紧急停止（Esc/打开任意界面也会自动交还）。

**配置**：`config/autopilot.json`（含全部字段，改动后 `/autopilot reload` 即时生效）；学习数据持久化于 `config/autopilot-learning.json`。

---

## 四、项目结构

```
src/main/java/com/autopilot/
├── AutopilotConfig.java        # 全部配置字段
├── AutopilotMod.java           # 入口
└── client/
    ├── AutopilotClient.java    # 命令/键位接线
    ├── ai/                     # 目标层：AiAgent/Grounder(候选生成)/AiClient(SSE)/PlanParser(候选选择)/TokenUsage(token监测)/SchemaValidator/MemorySummarizer/BackoffPolicy/ConfigStore(加密)…
    ├── brain/                  # 计划层：BrainController(事件+反射+反哺)/OfflineAgent(离线FSM)/PlanStep
    ├── learning/               # 内置学习：LearningSystem/PolicyNetwork(MLP策略网络)/DemonstrationRecorder(观察学习)/BanditModel/QTable/SpatialMemory/RewardTracker/ExperienceStore
    ├── safety/                 # 安全层：SafetyGuardrails/ProtectedBlocks
    ├── pathfinding/            # 技能层：AsyncPathfinder/FlowField(距离场)/WorldView(多层高度图)/SnapshotWorldView/Navigator(分段目标+沿墙状态机)
    ├── control/ action/ task/  # 技能层：控制器与任务（含新增右键任务）
    ├── ui/                     # 工程化：KeyBindings(F9切换显示/F10紧急停止)/HudOverlay(token常驻)
    └── mixin/ core(DebugMonitor)/ perception/ diagnostics/
```

---

## 五、已适配的 26.3 API（编译实测通过）

以下 26.3 的 API 差异已在代码中适配并实测编译通过，供后续维护参考：

1. **键位**：`KeyBindingHelper` → `net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper`（`keybinding` 包已更名 `keymapping`）；键位常量用 `InputConstants.KEY_F10`（int），分类用 `KeyMapping.Category.MISC`。
2. **屏幕**：`Minecraft.screen` 字段已移除，改 `setScreenAndShow(Screen)`；检测界面打开用 Fabric `ScreenEvents.AFTER_INIT`。
3. **背包/交互**：食物判断 `stack.has(DataComponents.FOOD)`（无 `isEdible()`）；丢弃用 `MultiPlayerGameMode.dropItem(player, whole)`；右键实体 `gm.interact(player, entity, new EntityHitResult(entity), hand)`；交换双手发 `ServerboundPlayerActionPacket(SWAP_ITEM_WITH_OFFHAND, pos, DOWN)`。
4. **岩浆**：26.3 无 `Blocks.FLOWING_LAVA`，统一用 `Blocks.LAVA`。
5. **玩家输入**：移动读 `player.input.keyPresses`（`Input.forward()/left()/jump()/shift()/sprint()`），攻击/使用读 `mc.options.keyAttack/keyUse.isDown()`。

---

## 六、许可证

[MIT License](LICENSE) — Copyright (c) 2026 AutoPilot contributors。可自由使用、修改、分发，但需保留版权与许可声明。

---

## 七、免责声明

- 本模组**仅供单人模式 / 私有服务器学习研究**使用。请勿在未获许可的公共服务器上运行自动化代理，这可能违反服务器规则并被封禁。
- 「完全接管玩家游玩」指自动化客户端操作能力，不代表绕过任何账号/平台/游戏的授权或安全机制。
- 请自行评估 AI 决策带来的风险（如误操作、消耗资源），本项目对由此产生的任何损失不承担责任。
