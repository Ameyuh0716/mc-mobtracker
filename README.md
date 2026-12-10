# YuhCore（雨核）

[English](README_EN.md) | 中文

Minecraft **1.12.2 Forge 客户端 Mod**：把「怪物追踪」和「连点器」合成一个模组。

- **追踪**：扫描附近怪物，画 3D 追踪框 + 连线 + 左上角 HUD，能接管客户端自带的 Baritone 自动寻路去追怪；
- **锚点**：开启追踪时记下当前位置为刷新点，锁定目标被击杀后自动回锚点再继续刷；
- **经验**：每分钟经验统计（累计经验 ÷ 墙钟时长），`/expclear` 清零；
- **连点器**：自动左键 / 自动右键 / 长按右键，5 档间隔（0.5s / 1s / 2s / 5s / 10s），状态显示在同一个 HUD 里。

**纯客户端实现，不发送任何聊天指令，服务器不需要安装。** 连点器不产生任何聊天提示，状态只看 HUD。

> **当前版本：`2.0.0`** —— 本版由 `MobTracker` 1.3.3 与 `AutoClick` 1.0.0 合并更名而来。
> 旧仓库 `mc-mobtracker` 已归档，请改用本仓库。

| 项目 | 说明 |
|---|---|
| 版本 | 2.0.0 |
| 游戏版本 | 1.12.2 |
| 加载器 | Forge 14.23.5.2854 / 2860 |
| 侧 | 仅客户端（Client-only） |
| 硬依赖 | 无 |
| 可选前置 | 自带 Baritone 的整合客户端（如 WWE / Inertia），自行获取，本仓库不附带 |

---

## 按键（7 个，全部中文）

在「选项 → 控制 → 雨核 YuhCore」里可改键。

| 默认键 | 功能 | 说明 |
|---|---|---|
| `Insert` | 开关怪物追踪 | 第一次开启时若锚点模式开启，会把当前位置记为锚点 |
| `Home` | 打开设置界面 | 里面还有方案界面（第 4 个按钮） |
| `End` | 设当前位置为锚点 | 顺手把锚点模式打开 |
| `[` | 自动左键 | 按一次开、再按一次关 |
| `]` | 自动右键 | 与「长按右键」互斥 |
| `B` | 长按右键 | 与「自动右键」互斥 |
| `;` | 切换点击间隔 | 0.5s / 1s / 2s / 5s / 10s 循环，选择会存进配置 |

> 连点器的四个键在 GUI 打开时也能用；但打开本模组自己的设置/方案/选怪界面时不会继续点击，
> 以免点「保存」时顺手打到背后的方块或怪。

旧版的两个按键「打开怪物方案」(F1) 与「立即回锚点」(J) 已移除：方案界面从设置界面进入，
回锚点改为锁定目标被击杀后自动触发。

## HUD

左上角从上到下，每一行都只在需要时出现，**共用同一个 y 游标，不会叠字**：

```
[追踪中] · 16 格
每分钟经验: 1234 (+7)
自动左键 1s
自动右键 1s
间隔 1s
3 个目标 · 半径 16 格 · 简易跟随中
精英骷髅（骷髅）  3.2m  HP 20/20
...
```

连点器那几行是红色的，只在你真的开了连点时才占行；关闭追踪后它们依然可见。

## 安装

1. **先删掉旧 jar**：`mods/` 里的 `[雨模组][怪物追踪]MobTracker-*.jar` 和 `[雨模组][连点器]AutoClick-*.jar`。
   YuhCore 的 modid 是 `yuhcore`，和 `mobtracker` 同名但不同 id；**旧 MobTracker 不删会触发 Forge 重复 mod 直接崩**，
   旧 AutoClick 不删则会出现两套键位、两套 HUD。
2. 把 `YuhCore-2.0.0.jar` 放进 `mods/`。
3. 启动游戏，进「选项 → 控制」确认 7 个键都是中文。

## 配置

只改 `config/yuhcore.cfg`（不要再去改 `mobtracker.cfg` / `autoclick.cfg`，它们已是历史文件）。

首次启动会自动迁移：

- `config/mobtracker.cfg` → `config/yuhcore.cfg`（**只复制，不删原文件**，方便回退旧版本）；
- `config/autoclick.cfg` 的间隔/间隔下标/HUD 开关 → 新配置的 `clicker` 段；
- 迁移完成后写一个 `config/yuhcore-migrated` 标记文件。**想重置配置**：删掉 `yuhcore.cfg` 与这个标记即可，
  否则下次启动会再次从旧文件迁移（这正是标记存在的理由）。
- 迁移失败不会影响启动，只会打 WARN 日志并用默认值。

怪物方案文件仍然叫 `config/mobtracker-presets.json`（历史遗留：改名会让已存的方案直接消失，故保持不动）。

两段配置：

| 段 | 内容 |
|---|---|
| `general` | 追踪半径、怪物类型/白名单、追踪框/连线、HUD 开关、跟随、锚点 |
| `clicker` | `intervalTicks`（间隔候选，tick）、`intervalIndex`（当前档位）、`showHud`（是否显示连点器行） |

## 自动跟随

不发送任何聊天指令：探测到客户端自带 Baritone 的 `IFollowProcess.follow(Predicate<Entity>)` 就直接把实体谓词交给它的 A\*；
探测不到就退化为内置的「直线走 + 自动跳」。回锚点同理，优先 Baritone 的 goto API。

## 从源码构建

```bash
JAVA_HOME=<JDK8 路径> ./gradlew clean build      # 产物：build/libs/[雨模组][雨核]YuhCore-2.0.0.jar
JAVA_HOME=<JDK8 路径> ./gradlew distJar          # Release 用：build/dist/YuhCore-2.0.0.jar（纯 ASCII 名）
```

`compileJava` 不等于交付：必须走 `build`（含 reobfJar），否则 jar 里是 MCP 名，进游戏会 `NoSuchMethodError`。

## v2.0.0 更新日志

- 更名：包 `com.example.yuhcore`、modid `yuhcore`、产物 `[雨模组][雨核]YuhCore`；
- 并入连点器：自动左键 / 自动右键 / 长按右键 / 切换间隔，**聊天栏红字全部移除，只留 HUD**；
- 按键从 5 个精简为 7 个：删「打开怪物方案」「立即回锚点」，分类合并为一个「雨核 YuhCore」；
- 语言文件从 `.json` 改为 1.12.2 真正生效的 `.lang`，键位与分类全中文；
- HUD 合并为单一绘制入口与单一游标，修复连点器状态行与追踪 HUD 叠字；
- 配置合并：单一 `Configuration`，旧 17 项键名不变以支持 1:1 迁移；
- 删除 `AutoClick` 独立模组类与它自己的配置文件读写，避免两个 `Configuration` 指向同一文件互相覆盖。
