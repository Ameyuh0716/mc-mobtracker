# Mob Tracker（怪物追踪）

[English](README_EN.md) | 中文

Minecraft **1.12.2 Forge 客户端 Mod**：一键扫描附近怪物，画 3D 追踪框 + 连线 + HUD 信息，
并能直接接管客户端自带的 Baritone 自动寻路去追怪。

面向的是「基于自带 Baritone 的整合客户端（如 WWE / Inertia 一类）」的使用场景：
原版 `#follow entity <id>` 在这些魔改客户端上会因为 `NoSuchFieldError: field_191308_b` 崩掉，
本 Mod 不走聊天指令、也不解析实体名，而是反射调用 Baritone 官方的
`IFollowProcess.follow(Predicate<Entity>)` 接口，把筛选好的实体谓词直接交给它的 A\* 寻路。

**纯客户端实现，不发送任何聊天指令，服务器不需要安装。**

> **当前版本：`1.2.0` 正式版**。HUD 目标名改为优先显示怪物的自定义名（RPG 服给每只怪单独起的名字），后面用括号补上原版类型名，例如「精英骷髅（骷髅）」。详见下方更新日志。升级前建议备份 `config/mobtracker.cfg`。

| 项目 | 说明 |
|---|---|
| 版本 | 1.2.0 |
| 游戏版本 | 1.12.2 |
| 加载器 | Forge 14.23.5.2854 / 2860 |
| 侧 | 仅客户端（Client-only） |
| 硬依赖 | 无（Baritone 为软依赖，可选） |

---

## 目录

- [功能特性](#功能特性)
- [按键](#按键)
- [安装](#安装)
- [配置](#配置)
- [自动跟随原理](#自动跟随原理)
- [HUD 状态说明](#hud-状态说明)
- [从源码构建](#从源码构建)
- [项目结构](#项目结构)
- [更新日志](#更新日志)
- [常见问题](#常见问题)
- [注意事项](#注意事项)

---

## 功能特性

- **附近生物扫描**：每 4 tick（约 0.2 秒）扫描一次周围生物，按距离排序，锁定最近的 N 个目标
- **3D 追踪框**：给每个目标画包围盒线框，颜色可选，穿透方块可见
- **目标连线**：从玩家眼睛位置到目标身体中心画一条连线，方便抬头就能看到方向
- **信息 HUD**：左上角显示目标数量、当前半径、跟随状态，以及最近 8 个目标的名字 / 距离 / 血量；名字优先取怪物的自定义名（RPG 服常见），括号内补原版类型名
- **类型过滤**：全部生物 / 敌对 / 中立·被动 / 自定义白名单
- **智能白名单**：注册名、`modid:name`、中文显示名、类名都能匹配，不区分大小写
- **自动跟随**：有 Baritone 就用它的 A\* 寻路（自动绕障、跨台阶、后台继续追）；水下目标自动切内置游泳跟随（会下潜）；没有 Baritone 则降级为内置简易跟随
- **粘性跟随**：打开聊天框、窗口失焦、目标短暂跑出扫描半径都不会中断寻路；只有按 `G` 关闭或玩家死亡才停止
- **锚点模式**（默认开）：开启追踪时把当前位置记为「刷新点」，锁定并追杀**锚点半径内**的目标；目标被击杀 / 消失后用 Baritone goto 走回锚点（绕墙过门，落水或寻路失败时退回内置直线），到达后重新选怪继续追。已锁定的目标跑出半径仍会继续追到死，避免边界怪反复脱战。原来的「以玩家为中心的追踪半径」已由它取代
- **可视化生物选择器**：网格列出所有已注册生物（刷怪蛋图标），点击即选、搜索框过滤、悬停看名字，不用再手敲白名单
- **配置 GUI**：游戏内按 `O` 直接调参数，改动实时预览；「保存并关闭」写入、「取消」整体回滚

---

## 按键

| 按键 | 功能 | 语言文件键 |
|---|---|---|
| `G` | 开 / 关追踪（第一次开启时自动设锚点） | `key.mobtracker.toggle` |
| `O` | 打开配置 GUI | `key.mobtracker.config` |
| `H` | 把当前位置设为锚点（换刷新点时用，也可在配置 GUI 里点按钮） | `key.mobtracker.anchor` |
| `J` | 立即回锚点（追丢了手动撤回） | `key.mobtracker.recall` |

四个按键都注册在「选项 → 控制 → 怪物追踪」分类下，可以改成任意键位。
默认选 `G` 是因为它离 WASD 近、单手好按；`H` / `J` 只在追踪开启时生效。

---

## 安装

1. 确认客户端是 **Forge 1.12.2**（14.23.5.2854 或 2860 均可）
2. 把 `MobTracker-1.2.0.jar` 放进 `.minecraft/mods`
   （Releases 下载的是这个 ASCII 名；本地构建产物叫 `[雨模组][怪物追踪]MobTracker-1.2.0.jar`，两个名字都能用）
3. 启动游戏，进入世界后按 `G` 开始追踪，按 `O` 打开配置

> 构建产物 `build/libs/[雨模组][怪物追踪]MobTracker-1.2.0.jar` 就是可直接安装的成品（Releases 里也有）；也可以按
> [从源码构建](#从源码构建) 自己编译。

---

## 配置

游戏内按 `O` 打开配置界面。界面里的改动会**实时预览**（渲染、跟随立刻按新值工作）：

- 点「保存并关闭」或按 `回车` → 写回 `config/mobtracker.cfg`
- 点「取消」或按 `ESC` → 所有设置还原成打开界面时的值，不写文件

所有设置也可以通过编辑 `config/mobtracker.cfg` 手动修改。

### 配置项一览

| 设置 | 默认值 | 可选范围 | 说明 |
|---|---|---|---|
| 锚点半径 | `16` 格 | 1 ~ 128 格 | GUI 里拖动滑条，最左端为 1 格；以锚点为中心搜怪，圈外的怪不会被选中。锚点模式关掉时退化为以玩家为中心 |
| 怪物类型 | 全部生物 | 全部 / 敌对 / 中立·被动 / 自定义白名单 | 点按钮循环切换 |
| 自定义白名单 | `cow,zombie,skeleton,creeper` | 逗号分隔 | 仅「自定义白名单」模式生效 |
| 选择生物▸ | — | 按钮 | 打开可视化生物选择器，见下节 |
| 追踪框 | 开 | 开 / 关 | 是否绘制目标包围盒 |
| 连线 | 开 | 开 / 关 | 是否绘制玩家 → 目标连线 |
| 信息 HUD | 开 | 开 / 关 | 关掉后只显示一行「[追踪中] + 状态」 |
| 框颜色 | 青色 | 青 / 红 / 绿 / 黄 / 洋红 / 白 | 追踪框颜色；连线为渐变，起点固定青色、终点用该颜色 |
| 最大目标数 | `32` | 8 ~ 128（步长 8） | 同时追踪的数量上限，按距离取最近的 |
| 停距 | `1.8` 格 | 1.0 / 1.2 / 1.5 / 1.8 / 2.0 / 2.5 / 3.0 / 4.0 | 仅内置跟随使用；Baritone 模式用 `followRadius` |
| 自动跟随 | 开 | 开 / 关 | 关掉后只画框，不移动 |
| 自动跳跃 | 开 | 开 / 关 | 仅内置跟随使用；Baritone 模式由它自己处理跳跃 |
| 锚点模式 | 开 | 开 / 关 | 击杀目标后自动回刷新点，再继续追怪 |
| 以当前位置为锚点 | — | 按钮 | 在 GUI 里把玩家当前位置设为锚点（等同 `H`） |

**仅能在配置文件里改的项**

| 键 | 默认值 | 说明 |
|---|---|---|
| `followRotationSpeed` | `12.0` | 内置跟随每 tick 最大转向角度（度）。调小转身更平滑，调大更贴目标 |
| `boxColor` | `0x00FFFF` | 追踪框颜色，任意 `0xRRGGBB`（GUI 只能选 6 种预设） |
| `mobCategory` | `0` | `0`=全部 `1`=敌对 `2`=中立/被动 `3`=自定义白名单 |
| `anchorReturnDistance` | `2.5` | 回到锚点多少格算「到家」，到达后自动继续追怪 |
| `hudNameColors` | `true` | HUD 里的怪物自定义名是否保留 `§` 颜色码。`false` 时统一显示白色 |

### 白名单写法

`customWhitelist` 用逗号分隔（中文逗号 `，` 也可以），每一项会自动做归一化：
转小写、去掉命名空间前缀、去掉空格。以下写法都能匹配到鸡：

```text
chicken, Chicken, minecraft:chicken, 鸡
```

匹配时依次比对 **注册名 → 本地化显示名 → 简单类名**（类名会自动去掉 `Entity` 前缀），
所以模组生物写 `modid:name` 或直接写类名（如 `iceandfire:fire_dragon` / `FireDragon`）都行。

> 白名单为空时，「自定义白名单」模式不会追踪任何生物。

### 可视化生物选择器

白名单输入框右侧的「选择生物▸」按钮会打开选择器，不用再记注册名：

- 网格展示 1.12.2 已注册的全部生物，图标就是各自的**刷怪蛋**，按中文名排序
- **点击**蛋切换选中（选中项附魔光效 + 金色边框），**滚轮**翻页，右侧有滚动条
- **悬停**显示「中文名 / 注册名 / 是否已选中」
- 顶部**搜索框**按中文名或注册名实时过滤
- 「清空选择」一键取消全部勾选；「保存并返回」把结果写回白名单
- 原有白名单里手输、映射不到注册名的项（如自定义中文别名）会原样保留
- 保存后自动把「怪物类型」切到**自定义白名单**，否则设置不生效

> 选择器只修改待保存的配置，不会立刻写文件：回到配置界面后点「保存并关闭」才落盘，
> 点「取消」会连同这次勾选一起回滚。选择器里的「取消」/`ESC` 同样是放弃本次勾选。

### 配置文件示例

`config/mobtracker.cfg`（Forge 标准配置格式，改完重启游戏或重新打开 GUI 生效）：

```cfg
# Configuration file

general {
    # Tracking radius in blocks (minimum 1)
    D:trackingRadius=16.0

    # 0=all, 1=hostile, 2=neutral/passive, 3=custom whitelist
    I:mobCategory=0

    # Comma separated entity IDs, used when mobCategory=3
    S:customWhitelist=cow,zombie,skeleton,creeper

    # Draw a bounding box around each tracked mob
    B:renderBox=true

    # Draw a line from the player to each tracked mob
    B:renderLine=true

    # Show target info on the HUD
    B:showHud=true

    # Box color in 0xRRGGBB format
    I:boxColor=65535

    # Maximum number of mobs tracked at once
    I:maxTargets=32

    # Automatically walk towards the nearest tracked mob
    B:autoFollow=true

    # Stop walking when within this distance of the target
    D:followStopDistance=1.8

    # Jump when stuck or when the target is higher up
    B:autoJump=true

    # Maximum turn speed in degrees per tick
    D:followRotationSpeed=12.0
}
```

> `boxColor` 在文件里是十进制整数，`0x00FFFF` = `65535`。

---

## 自动跟随原理

跟随逻辑在 [`AutoFollow.java`](src/main/java/com/example/mobtracker/AutoFollow.java)，
三条路径自动切换：

### 1. Baritone 寻路（首选·陆地目标）

[`BaritoneBridge.java`](src/main/java/com/example/mobtracker/BaritoneBridge.java) 用反射连接
`baritone.api.BaritoneAPI`，拿到 `getFollowProcess()`，再取 `IFollowProcess` 接口上的
`follow(Predicate<Entity>)` / `cancel()` / `isActive()`。

- 用**接口方法签名**查找，避免整合包里实现类被混淆导致 `getMethod` 失败
- 支持全局 `Predicate` 版本，直接复用本 Mod 的类型 / 白名单筛选，**完全不解析实体名**，
  因此绕开了 `follow entity` 会踩到的 `NoSuchFieldError: field_191308_b`
- 只在「开始跟随」或「锁定目标变化」时调用 `follow`，同一目标不会每 tick 重置寻路
- 锚点模式下谓词锁定到当前目标（`entity == lockedTarget`），Baritone 不会自己换怪
- 真实寻路完全交给 Baritone：A\* 路径、避障、跳跃、跨台阶、后台寻路都是它自带的

停止距离由 Baritone 的 `followRadius` 设置决定（默认 2 格），GUI 里的「停距」对它无效。

同一条反射链还接了**回锚点用的 goto**：`getCustomGoalProcess()` → `ICustomGoalProcess` 上的
`setGoalAndPath(Goal)`（旧版没有时退化为 `setGoal` + `path`），goal 用
`GoalNear(x, y, z, range)`，range 取 `anchorReturnDistance`。goto 与 follow 都是
Baritone 的 process，二者互斥，所以切入 goto 前先 `cancel()` follow，到达后再
`onLostControl()` 把 custom goal 清掉，避免它压在 follow 上面。

### 2. 内置游泳跟随（水下目标）

Baritone 1.12.2 的寻路不会主动下潜：`okIfWater` 只影响建造时的方块判定，
`assumeWalkOnWater` 是「假设能走在水面」，都不是跟随水下目标的开关，
而且玩家自己潜入水中后 Baritone 也会直接停摆。所以当**玩家自己在水里**或
**最近的目标在水里（或属于水生生物）**时，本 Mod 会 `cancel()` Baritone 并切到内置跟随：

- 入水后按目标深度自动按 `Shift` 下潜 / `Space` 上浮，能一路游到水底目标
- 水中禁用岸上的自动跳跃，避免一边下潜一边被顶回水面
- 玩家和目标都回到陆地后，自动切回 Baritone（不需要手动干预）

### 3. 内置简易跟随（回退）

客户端没有 Baritone（或 API 不兼容）时启用：

- 把 `player.movementInput` 替换为自定义的 `FollowInput`，每 tick 朝目标转向前进
- 转向速率由 `followRotationSpeed` 限制，不会瞬间甩头
- 距离小于「停距」就停步，方便直接近战
- 连续 8 tick 没位移判定为卡住，自动左右侧移绕行；卡太久就反向
- `collidedHorizontally`、长期卡住、或目标高出 0.6 格以上时自动跳跃（受「自动跳跃」开关控制）
- 关闭追踪时把玩家原本的 `MovementInput` 原样放回

### 4. 锚点模式：击杀后回刷新点

[`AnchorManager.java`](src/main/java/com/example/mobtracker/AnchorManager.java) 维护
`IDLE → FOLLOW → RETURNING → FOLLOW` 三态：

1. 第一次按 `G` 开启追踪（或按 `H`、GUI 里点「以当前位置为锚点」）时，
   记录玩家当前坐标为刷新点。
2. `EntityTracker` 改为**以锚点为中心**按锚点半径扫怪（关闭锚点模式时仍以玩家为中心）。
   `FOLLOW` 时从 HUD 同一份 `tracked` 列表里挑最近的可匹配目标并**锁定**；
   Baritone 谓词只认这一只，所以左上角显示的和实际追的是同一只。
3. 每 tick 检查锁定目标：`isDead`、被服务端移除（不在 `loadedEntityList` 中）、
   或切换了世界，都视为「已击杀 / 消失」→ 进入 `RETURNING`。
4. `RETURNING` 时先取消 Baritone 的 follow，再用 `ICustomGoalProcess.setGoalAndPath(GoalNear)`
   发起一次 goto，交给 Baritone 的 A* 走回锚点——能绕墙、过门、上下梯子、跨沟。
   水下不交给 Baritone（它不会主动下潜），直接用内置 `FollowInput` 上浮下潜。
5. `GoalNear` 的到达半径取 `anchorReturnDistance`（默认 2.5 格，至少 1 格）；
   进入范围后 `AnchorManager` 切回 `FOLLOW`，同时 `stopGoTo()` 清掉 custom goal，
   避免它压在 follow 上面导致「到家了却不追怪」。
6. goto 失败兜底：Baritone 放弃寻路、连续 10 秒没靠近、超时（15 秒 + 每格 0.4 秒）、
   中途落水，都会立刻 `stopGoTo()` 并退回内置直线移动把最后一段走完；
   本次回锚不再重试 goto，避免在卡点上来回抖动。

锚点半径只决定「以锚点为中心搜哪些怪」：还没锁定的怪在圈外就不会被选中；
但**已经锁定的目标跑出圈仍会继续追**，直到击杀或从世界消失才回家——
否则怪站在圈边时会出现「追到边界→回家→再追」的死循环。
按 `J` 可随时手动撤回；再次按 `H` 或在 GUI 点按钮，会在当前位置重设锚点并立即恢复追怪。
切换维度后旧锚点坐标失效，插件会自动丢弃，需要重新设一次。

关闭锚点模式后行为与旧版完全一致：`tracked` 只管 HUD / 框，Baritone 用通配谓词自由追怪。

### 粘性跟随

`wantFollow` 只取决于三个条件：`G` 开关打开、`autoFollow` 为开、玩家存活。
**刻意不检查**下面这些瞬时状态，因为它们会把 Baritone 的寻路误掐断：

| 被排除的条件 | 原因 |
|---|---|
| 是否打开了 GUI / 聊天框 | Baritone 本就支持后台寻路，开背包继续追 |
| 窗口焦点是否在游戏上 | 同上 |
| `EntityTracker.tracked` 是否为空 | 小半径下目标会短暂脱离扫描范围，但 Baritone 的谓词会自己在世界里找目标（锚点模式下改用锁定目标，没有目标时就停在锚点等刷新） |

所以只有按 `G` 关闭追踪或玩家死亡，才会真正调用 `cancel()` 并恢复手动控制。

---

## HUD 状态说明

左上角第一行形如 `[追踪中] 3 个目标 · 锚点半径 16 格 · Baritone寻路中 · 锚点 7.3格`
（关闭锚点模式时显示「半径」）：

| 状态文字 | 含义 |
|---|---|
| `Baritone寻路中`（绿） | 已接入 Baritone，由它的 A\* 寻路追击（陆地目标） |
| `Baritone回锚中`（绿） | 回锚点也交给 Baritone goto，能绕障走回刷新点 |
| `直线回锚中`（绿） | Baritone goto 不可用/放弃/落水，改用内置直线移动回锚 |
| `水下游泳跟随`（绿） | 玩家或目标在水里，已切内置跟随并自动下潜 |
| `简易跟随中`（绿） | 未检测到 Baritone，使用内置直线跟随 |
| `仅显示`（红） | 关闭了自动跟随，只画框和连线 |
| `[回锚点中: 目标已击杀]`（黄） | 目标已结束，正在自动走回刷新点 |
| `锚点 7.3格`（金） | 当前位置离锚点的距离（锚点模式开启时显示） |

HUD 关闭后只显示 `[追踪中] [Baritone寻路] / [Baritone回锚] / [直线回锚] / [水下游泳跟随] / [简易跟随] / [仅显示]` 这一行。
目标列表最多列出最近 8 个，格式为 `自定义名（原版类型名）  距离m  HP 当前/最大`；
没有自定义名的怪只显示类型名，例如 `骷髅  8.4m  HP 20/20`，
RPG 服里带名字的怪显示为 `精英骷髅（骷髅）  8.4m  HP 20/20`；锚点模式下当前锁定的那只前面会有绿色 `[锁]`。

---

## 从源码构建

需要 **JDK 8**。项目自带 Gradle Wrapper（4.9）与 ForgeGradle 3 配置。

```bash
# macOS / Linux
./gradlew build

# Windows
gradlew.bat build
```

产物：`build/libs/[雨模组][怪物追踪]MobTracker-1.2.0.jar`

> 首次构建会下载 Gradle 发行版、Forge 与 MCP 映射，需要联网并等待数分钟。
> 建议设置 `JAVA_HOME` 指向 JDK 8，更高版本的 JDK 无法编译 1.12.2 的 ForgeGradle 项目。

调试运行（自动拉起一个装好本 Mod 的客户端）：

```bash
./gradlew runClient
```

---

## 项目结构

```text
src/main/java/com/example/mobtracker/
├── MobTracker.java        # @Mod 主类，注册配置与代理
├── KeyBindings.java       # G / O 按键注册与处理
├── Config.java            # config/mobtracker.cfg 读写
├── EntityTracker.java     # 每 4 tick 扫描、过滤、排序目标
├── AutoFollow.java        # 跟随调度 + 内置 FollowInput
├── AnchorManager.java     # 锚点模式状态机（击杀后回刷新点）
├── BaritoneBridge.java    # 反射接入 Baritone follow / goto API
├── RenderHandler.java     # 3D 线框 / 连线 / HUD 渲染
├── GuiConfigScreen.java   # 游戏内配置界面（实时预览 + 保存 / 取消）
├── GuiMobSelector.java    # 可视化生物选择器（刷怪蛋网格）
└── proxy/                 # 客户端 / 服务端代理
```

---

## 更新日志

### v1.2.0（正式版）

- **HUD 目标名改为「自定义名（原版类型名）」**：RPG 服会给每只怪单独命名（同名类型、不同名字），旧版只显示类型名，分不清追的是哪一只；现在优先显示怪物自己的名字，括号里补原版类型名，例如 `精英骷髅（骷髅）`
- **保留名字颜色**：自定义名里的 `§` 颜色码原样保留，像 `堕落 | 恶灵`（前半白、后半青）在 HUD 上也是同样的配色，和头顶名字牌一致；把 `hudNameColors` 设为 `false` 可统一显示白色
- 结尾孤立的 `§` 会被清掉，避免截断的名字把后面的距离/血量串色或吞字；名字为空或与类型名相同时不重复显示括号
- 类型名仍按「内置中文名 → zh_cn 语言包 → 客户端语言 → 注册名」的顺序取，英文客户端也能显示中文
- 白名单匹配、类型过滤与跟随逻辑完全未改动；按中文名 / 注册名写白名单的行为和以前一致

### v1.1.1（正式版）

- **性能**：白名单改为按配置字符串缓存。此前 Baritone 谓词会对世界里每个实体调用匹配，每次都拆分字符串并新建 `HashSet`，长时间运行后产生大量短命对象，GC 压力把帧率拖垮——这是"开久了严重掉帧"的主因
- **性能**：缓存 Baritone freelook 的反射字段，不再每 tick 走一遍 `Class.forName` + `getMethod` + `getField`
- **性能**：追踪框改为直接传相机空间偏移量，不再每帧为每个目标创建两个 `AxisAlignedBB`；HUD 去掉每帧 `String.format`
- **性能**：刷怪蛋选择器缓存 `ItemStack`；实体消失检测由每 4 tick 降到每 16 tick；配置界面按钮不再随窗口缩放累积
- **修复**：内部版本号从残留的 `1.0.5` 同步为 `1.1.1`

### v1.1.0（正式版）

**锚点模式**
- 新增锚点模式（默认开）：开启追踪时把当前位置记为「刷新点」，锁定并追杀锚点半径内的目标；目标被击杀 / 消失后自动回锚，到达后重新选怪继续追
- 配置 GUI 用「锚点半径」取代原来的「追踪半径」：以锚点为中心搜怪，新增锚点模式开关与「以当前位置为锚点」按钮
- 新增按键 `H`（设锚点）与 `J`（立即回锚）
- 回锚优先用 Baritone 的 `goto`（`GoalNear`，能绕墙过门上下楼）；中途落水、goto 放弃 / 卡住 / 超时则退回内置直线移动
- 切换维度自动丢弃旧锚点，避免拿着主世界坐标在下界 / 末地乱走

**一致性修复**
- Baritone 谓词锁定到当前目标，左上角显示的和实际追击的不再是两只
- 取消 follow / goto 后清理残留路径与输入覆盖，避免 Baritone 与内置控制抢输入
- 打开 GUI / 聊天框时按键不再误触改锚点

### v1.0.6（正式版）

**拼音模糊搜索**
- 生物选择器搜索框新增拼音支持：打 `ni` / `niu` 能搜到牛，打 `tkl` 搜到铁傀儡，打 `dxzz` 搜到洞穴蜘蛛
- 同时支持全拼前缀、首字母缩写、以及全拼任意位置包含；中英文搜索照旧可用
- 覆盖 1.12.2 全部 49 种原版生物，内置常用汉字->拼音表兜底，资源包语言名也能匹配

### v1.0.5

**水下追踪速度修复**
- 修复**岸上龟速 / 水里蠕动**：旧版用 `Shift` 下潜，1.12.2 里潜行会把水平速度压到 25% 且禁止疾跑；现在改为直接控制垂直速度，不再潜行
- 水下自动跟随现在会**主动疾跑**，油门保持在全速区间；到达目标时自动收油，避免冲过头
- 自由视角（`freelook`）下也能正常疾跑：目标投影值会抬到疾跑阈值以上
- 修复**渐变油门被每帧清零**导致疾跑永远触发不了的隐蔽 bug（改用持久字段保存平滑值）
- 岸上继续用 Baritone 寻路绕障，只有真正下水才切内置游泳跟随

**中文名显示修复**
- 修复部分生物（如 `villager_golem` 铁傀儡）在选择器里仍显示英文注册名的问题
- 完整恢复 1.12.2 的中文名解析：按实体类名键（`entity.VillagerGolem.name`）查询，直接读取 `zh_cn.lang`，内置全部 49 种原版生物中文名
- 搜索、排序、悬停提示、白名单的中文匹配在所有语言环境下都可用

### v1.0.3

**水下追踪**
- 修复**水下追不上**：Baritone 1.12.2 不会主动下潜，玩家或目标在水里时自动切到内置游泳跟随（按 `Shift` 下潜 / `Space` 上浮），都回到陆地后自动切回 Baritone
- 修复**鱿鱼在「中立/被动」分类扫不到**：1.12.2 的鱿鱼是 `EntityWaterMob` 而不是 `EntityAnimal`
- HUD 新增「水下游泳跟随」状态，方便确认当前走的是哪条跟随路径

**跟随视角平滑 + 自由视角**
- 视角更新从 20Hz 的 ClientTick 移到逐帧 RenderTick，按真实帧间隔做指数插值，帧率越高越顺滑，不再有“掉帧感”
- 转向按角度误差比例插值，接近目标逐渐减速，水中上浮 / 下潜加入迟滞（0.8 格启动、0.25 格松开），不再来回过冲
- 新增平滑俯仰，水下会自然看向目标；配置里的「转向速度」控制视角跟手快慢（数值越大越灵敏）
- **自由视角跟随**：内置跟随会读取 Baritone 的 `freelook` 设置并遵守——镜头完全交给玩家，但角色靠「把目标世界方向投影到玩家当前朝向」来照样游向目标
- 配置界面新增「跟随视角」三态按钮：`随Baritone设置`（默认）/ `始终自由(不转镜头)` / `始终跟随(转镜头)`，没装 Baritone 也能用；HUD 跟随状态后出现 `[自由视角]` 标识

**中文搜索 + 中文白名单**
- 修复生物选择器只能搜英文：原实现用注册名去查本地化键（键错了），现在新增 `MobNames`，内置 1.12.2 全部原版生物中文名 + 修正 I18n 键
- 选择器的搜索框、排序、悬停提示**中英文都能搜**（中文名 / 注册名 / 本地化名任一命中），英文客户端下也能显示中文
- 白名单手输中文名（如 `牛,僵尸`）现在能真正匹配到实体；HUD 目标名也优先显示中文

### v1.0.2

- 修复**生物选择器布局**：标题/副标题/搜索框/网格重新排布，文字不再压框
- 修复**点搜索框误选蛋**：点搜索框下沿不再穿透选中第一行生物
- 修复**洞穴蜘蛛无法匹配**：名字归一化去掉下划线，`cave_spider` / `CaveSpider` 现在都能匹配
- 白名单没匹配上目标时，HUD 显示附近生物诊断信息，方便排查名字问题
- 跟随改为「粘性」：打开聊天框、窗口失焦、目标短暂出半径都不会中断 Baritone 后台追怪

### v1.0.1

- 新增**可视化生物选择器**（配置界面里的「选择生物▸」）：刷怪蛋网格、点击选中、
  搜索过滤、悬停提示，保存后自动切到「自定义白名单」
- 修复配置界面的「取消」并**不生效**的问题：现在「取消」/`ESC` 会回滚所有设置且不写文件
  （打开选择器期间也不会偷偷落盘）
- 打开选择器前先同步滑条与输入框，返回后不会丢失刚调好的半径 / 手输内容

### v1.0.0

- 首个版本：附近生物扫描、3D 追踪框、玩家连线、HUD、类型过滤 / 白名单、
  Baritone `follow(Predicate)` 自动跟随 + 内置简易跟随

---

## 常见问题

**Q：按 G 没反应？**
确认已进入世界（不是主菜单 / 服务器选择界面），并检查「选项 → 控制」里
「怪物追踪」分类下的键位是否和其它 Mod 冲突。聊天框打开时按键会被输入框吃掉。

**Q：回锚点显示「直线回锚中」，为什么不用 Baritone？**
三种情况会退回内置直线：客户端没有 Baritone / `ICustomGoalProcess` 反射失败；回锚途中落水
（Baritone 不会主动下潜）；goto 被判定卡住或超时（连续 10 秒没靠近，或超过 15 秒 + 每格 0.4 秒）。
前两种在 `logs/latest.log` 的 `[MobTracker-Baritone]` 里会有原因，第三种是保护机制，
本次回锚不会反复重试 goto，避免在卡点上来回抖动。

**Q：HUD 显示「简易跟随中」，但客户端明明有 Baritone？**
说明 `baritone.api.BaritoneAPI` 反射失败（版本差异或 API 被裁掉），此时
`logs/latest.log` 里会有 `[MobTracker-Baritone]` 开头的一行原因。内置跟随只能在平地直线追，
复杂地形容易卡住。

**Q：追踪框不显示？**
依次检查：`G` 是否开启、半径是否过小、怪物类型过滤是否把目标排除了、
配置里 `renderBox` / `renderLine` 是否都关了。

**Q：白名单里写了名字但没生效？**
确认「怪物类型」切到了「自定义白名单」；名字建议用 F3 悬停看到的注册名，或直接填中文显示名。

**Q：半径被改成了 16，我明明设过 48？**
旧版本默认值是 48，`1.0.0` 在首次加载时会把「仍是 48 的旧默认值」自动降到 16，
只迁移一次（`radiusMigratedV2` 标记），之后手动设的值不会再被覆盖。

**Q：跟随时按键没反应？**
自动跟随会覆盖移动输入，按 `G` 关闭追踪即可立刻恢复手动控制，同时自动 `cancel()` Baritone 的 follow。

**Q：选择器里搜不到某个生物？**
选择器只列出已注册的 `EntityLivingBase` 且排除玩家，确认该生物已由对应 Mod 注册。
也可以只输入注册名片段（如 `dragon`）或中文名的一部分来过滤。

**Q：在配置界面调了半天，按 `ESC` 后全变回去了？**
`ESC` 和「取消」是真正的回滚——会把所有设置还原成打开界面时的值。想保留改动请点
「保存并关闭」或按 `回车`。

---

## 注意事项

- 这是**客户端 Mod**，服务器无需安装，只影响你自己的画面与移动
- 部分服务器把「高亮其他生物」或「自动移动」视为作弊 / 反作弊重点检测对象，
  进服前请先阅读服务器规则，后果自负
- 追踪框用的是实体原版包围盒；模组生物如果包围盒异常，看起来可能会偏大或偏小
- 扫描范围按立方体计算（X/Y/Z 各 ±半径），不是球体；锚点模式开启时以锚点为中心，关闭时以玩家为中心
- 只追踪 `EntityLivingBase`，**主动跳过其他玩家**，因此不会高亮 PVP 目标
- 与 OptiFine、Shaders 共存未做专门适配；线框使用 `RenderWorldLastEvent` + 关闭深度测试绘制，
  光影包下可能出现线条被覆盖或颜色偏差

---

## English Documentation

Full English documentation: **[README_EN.md](README_EN.md)**
