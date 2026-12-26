# AutoPilot — 完全接管玩家游玩的 Minecraft 模组（Fabric / Minecraft 26.3）

一个能「完全接管玩家游玩」的客户端模组：由 AI 大模型（OpenAI 兼容 API）做高层决策，配合异步寻路、三层大脑状态机、安全护栏与底层动作控制器，自动完成移动、挖掘、放置、右键交互、战斗、进食等操作。

> 版本：`0.4.0`（在 `autopilot-0.2.6.jar` 基础上重构，0.3.0 → 0.4.0 加入寻路增强与内置学习 AI）
> 目标：Minecraft **26.3** · Fabric Loader **0.20.1** · Fabric API **0.170.0+26.3** · **Java 25**

---

## 一、本次重构解决了什么

### 🔴 架构层
- **寻路移出主线程**：`AsyncPathfinder` 在主线程捕获世界快照（`SnapshotWorldView`），后台单线程执行 A*，带**时间预算**（默认 250ms），**超时返回次优部分路径**，不再阻塞渲染线程掉帧。
- **跳点压缩**：`Pathfinder` 支持 4 方向 JPS 式「走廊压缩 + 强制邻居」检测（`pathJumpPoint` 可开关），显著减少展开节点。
- **贪心降级**：客户端 `ClientLevel` 只有已加载区块，跨区块无法全局规划时退化为「朝目标方向走 + 到达后局部重寻路」。
- **三层大脑**：目标层（`AiAgent` 定大目标）→ 计划层（`BrainController` 事件检测 + 规则反射 + 步骤排序）→ 技能层（`Task`/控制器）。LLM 只在关键节点介入。

### 🟠 AI 工程层
- **结构化输出校验**：`SchemaValidator` 校验坐标越界/空气方块/超距/槽位越界，非法参数反馈回 LLM **自动重试**（`aiMaxRetries`）。
- **结构化 JSON 观测**：`ObservationBuilder` 输出 JSON 而非纯文本，省 token。
- **摘要式长记忆**：`MemorySummarizer` 把历史压缩成「已做过什么 / 资源在哪」。
- **ReAct 反思**：无动作的「思考」结果触发有界续推（`aiReActMaxTurns`）。
- **SSE 流式**：`AiClient` 支持流式（含 tool_call 分片重组），失败回退非流式。
- **指数退避 + 降级**：连续失败不再「5 次直接关闭」，而是指数退避 + 切换备选模型 + 本地规则反射兜底。

### 🟡 安全层
- **安全护栏**：`SafetyGuardrails` 禁止进入岩浆/虚空、受保护方块白名单（`ProtectedBlocks`）、低血量撤退反射；寻路把岩浆视为不可通行。
- **人工紧急接管**：AI 控制中打开任意界面（Esc 暂停/背包/聊天）即交还控制；另有 `F10` 紧急停止键。
- **世界切换重置**：`AutopilotSession` 检测世界/维度切换后重置任务队列、AI 历史、计划、安全登记。
- **交互保护**：`InteractionController` 所有 `MultiPlayerGameMode` 调用加判空 + 死亡/无权限 + 冷却延迟保护。

### 🟢 工程化
- **图形化配置面板**：`ConfigScreen`（按 `K` 或 `/autopilot gui`），改动即时生效并保存。
- **HUD 调试**：`HudOverlay` 显示接管/AI/任务/目标/错误 + 寻路路径小地图。
- **配置热更新**：`/autopilot reload` 从磁盘重载并即时生效。
- **API Key 加密**：`ConfigStore` 用 AES-GCM（密钥派生自本机用户名）加密 Key，失败自动回退明文。

### ➕ 新增右键交互
`interactBlock`（指定面 + 潜行）、`useItemOnEntity`（右键实体：喂食/交易/装鞍）、`dropItem`（丢弃）、`swapHands`（交换双手）、`holdUse`（持续使用：进食/拉弓）、`sneak`（潜行）。

### 🔧 寻路增强（v0.4.0）
- **岩浆/仙人掌不可站**：`WorldView.isHazardous` 让脚下是岩浆/仙人掌的位置判为不可站，挡掉大量「走进岩浆」的路径。
- **视线校验**：移动前对 waypoint 做 `clip()` 射线检测，被挡立即重寻，不必等卡住脱困慢悠悠自救。
- **推进失败计数**：`Path.follow` 用「连续 N tick 无法靠近即强制推进」替代固定 0.3 格阈值，不再在单个点前死等。
- **贪心侧向滑移**：无完整路径时「朝目标走一格 + 障碍侧向滑移（沿墙走）」，不直线硬撞。
- **路径重验证**：每 N tick 抽样校验前方 waypoint 是否仍可通行；世界切换自动 reset。

### 🧠 内置学习 AI（v0.4.0，无 LLM 也能玩）
- **经验采集**：任务成败、掉血/坠落、采集资源、卡住次数等作为奖励信号。
- **多臂老虎机**：学「这种地形下左绕 vs 右绕哪个更常脱困」，反哺寻路绕障方向。
- **情境→动作 Q 表**：按（血量/威胁/饥饿/时间/地形）学「何时进攻/撤退/进食/躲避」。
- **空间记忆**：危险区（岩浆/悬崖/刷怪点）、资源点、已探索区块持久化，避免反复踩坑。
- **反哺**：绕行方向/进食/战斗偏好写回 `BrainController`；有网时经验摘要注入 LLM prompt。
- **离线脚本智能体**：`OfflineAgent` 用完整 FSM + 目标栈（生存 > 采集 > 建造 > 探索），不联网也能完成采集/建造/生存闭环。

---

## 二、构建

**前置：JDK 25**（`options.release=25`，Minecraft 26.3 类文件为 Java 25 字节码，javac 17 无法读取）。

```bash
# 若已配置 gradle-wrapper.jar，直接：
./gradlew build          # Linux / Git Bash
gradlew.bat build        # Windows

# 产物：build/libs/autopilot-0.4.0.jar，放入 mods/ 即可
```

若仓库未含 `gradle/wrapper/gradle-wrapper.jar`（网络受限），先本地安装 Gradle 9.8.2 后：

```bash
gradle wrapper --gradle-version 9.8.2   # 生成 wrapper
gradle build
```

> 注：Minecraft 26.1 起 Mojang 停止混淆、使用官方映射，Loom/Gradle 主要用于拉取依赖；
> 理论上也可直接 `javac` 官方类名编译，但标准流程仍推荐用 Loom。

---

## 三、使用

| 命令 | 说明 |
| --- | --- |
| `/autopilot on/off/toggle` | 开关接管 |
| `/autopilot status` | 状态 |
| `/autopilot stop` | 停止并清空队列 |
| `/autopilot gui` | 打开配置面板 |
| `/autopilot reload` | 从磁盘重载配置 |
| `/autopilot goto <x> <y> <z>` | 移动 |
| `/autopilot mine` | 挖掘准星方块 |
| `/autopilot interact <x> <y> <z> <face>` | 右键指定面 |
| `/autopilot useEntity <type>` | 右键实体 |
| `/autopilot drop` | 丢弃手持物品 |
| `/autopilot ai on [目标]` | 开启 AI 接管（可带自然语言目标） |
| `/autopilot ai goal/key/base/model` | AI 参数 |

**键位**：`K` 打开配置面板，`F10` 紧急停止（Esc/打开任意界面也会自动交还）。

**配置**：`config/autopilot.json`（含全部字段）；GUI 面板覆盖常用项。

---

## 四、项目结构

```
src/main/java/com/autopilot/
├── AutopilotConfig.java        # 全部配置字段
├── AutopilotMod.java           # 入口
└── client/
    ├── AutopilotClient.java    # 命令/键位/HUD/配置面板接线
    ├── ai/                     # 目标层：AiAgent/AiClient(SSE)/SchemaValidator/MemorySummarizer/BackoffPolicy/ConfigStore(加密)…
    ├── brain/                  # 计划层：BrainController(事件+反射+反哺)/OfflineAgent(离线FSM)/PlanStep
    ├── learning/               # 内置学习：LearningSystem/BanditModel/QTable/SpatialMemory/RewardTracker/ExperienceStore
    ├── safety/                 # 安全层：SafetyGuardrails/ProtectedBlocks
    ├── pathfinding/            # 技能层：AsyncPathfinder/Pathfinder(JPS)/WorldView(危险判定)/SnapshotWorldView/Navigator(视线+侧向滑移)
    ├── control/ action/ task/  # 技能层：控制器与任务（含新增右键任务）
    ├── ui/                     # 工程化：ConfigScreen/HudOverlay/KeyBindings
    └── mixin/ core/ perception/ diagnostics/
```

---

## 五、API 假设与可能需要微调的点

以下 API 依据 Minecraft 26.3 官方映射与 Fabric 文档编写，若编译报错，最可能需微调这几处：

1. **键位**：`KeyMapping` / `KeyMapping.Category.register` / `InputConstants.Type.KEYBOARD` / `KeyMapping.consumeClick()`。`InputConstants` 的包路径若为 `net.minecraft.client.InputConstants`（而非 `com.mojang.blaze3d.platform.InputConstants`），改一处 import 即可（26.3 输入已 SDL 化）。
2. **HUD**：`HudElementRegistry.attachElementBefore` / `VanillaHudElements.CHAT` / `GuiGraphicsExtractor` / `DeltaTracker` 的 import 路径，以本机 Fabric API 实际包名为准（方法名 `fill`/`text` 来自官方文档）。
3. **背包/交互**：`ItemStack.isEdible()`、`Player.drop(boolean)`、`Inventory.swapHands()` 三个方法名若与 26.3 实际签名有出入，各改一行即可。
4. **开界面**：`Minecraft.setScreenAndShow(Screen)`（26.2 起 `setScreen` 改名）。

其余均复用原 jar 中已验证可编译的官方映射 API（`Identifier`、`BlockPos.containing`、`Component.literal`、`ClientInput`/`Input`、`MultiPlayerGameMode` 等）。
