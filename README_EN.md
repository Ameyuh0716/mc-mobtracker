# YuhCore

[中文](README.md) | English

A Minecraft **1.12.2 Forge client-side mod** that merges two tools into one jar: a mob tracker
and an auto clicker.

- **Tracking**: scans nearby mobs, draws 3D highlight boxes, a line to each target and a HUD,
  and can hand the hunt to the client's built-in **Baritone** A\* pathfinder;
- **Anchor**: remembers your spawn point when tracking starts, returns there automatically after
  the locked target dies;
- **XP**: XP-per-minute HUD (total XP ÷ wall-clock time), reset with `/expclear`;
- **Clicker**: auto left click / auto right click / hold right button, five intervals
  (0.5s / 1s / 2s / 5s / 10s), with its state shown in the *same* HUD block.

**Client-only.** It sends no chat commands and the server does not need to be modified.
The clicker prints nothing to chat — its state lives in the HUD only.

> **Current version: `2.0.0`** — this release merges `MobTracker` 1.3.3 and `AutoClick` 1.0.0.
> The old `mc-mobtracker` repository is archived; use this one instead.

| Item | Value |
|---|---|
| Version | 2.0.0 |
| Minecraft | 1.12.2 |
| Loader | Forge 14.23.5.2854 / 2860 |
| Side | Client only |
| Hard dependencies | None |
| Optional | A Baritone-bundling client (WWE / Inertia style); get it yourself, not shipped here |

---

## Keybinds (7 keys, Chinese labels in game)

Configurable under `Options → Controls → 雨核 YuhCore`.

| Default | Action | Notes |
|---|---|---|
| `Insert` | Toggle tracking | First activation also records the anchor when anchor mode is on |
| `Home` | Open settings GUI | The presets screen is button #4 inside it |
| `End` | Set anchor here | Turns anchor mode on as a side effect |
| `[` | Auto left click | Toggle |
| `]` | Auto right click | Mutually exclusive with hold-right |
| `B` | Hold right button | Mutually exclusive with auto right click |
| `;` | Cycle click interval | 0.5s / 1s / 2s / 5s / 10s, persisted to config |

The clicker hotkeys also work while a GUI is open — except inside this mod's own settings /
presets / mob-picker screens, so clicking "Save" never hits the block or mob behind it.

Two keys from the old version were removed: "open mob presets" (F1) and "return to anchor now" (J).
Presets are reachable from the settings GUI; returning to the anchor now happens automatically
after the locked target dies.

## HUD

Top-left, top to bottom, each line appears only when relevant and all of them share **one y cursor**
(no overlapping text):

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

The clicker lines are red and only occupy rows while the clicker is actually running — and they stay
visible when tracking is off.

## Installation

1. **Delete the old jars first**: `[雨模组][怪物追踪]MobTracker-*.jar` and
   `[雨模组][连点器]AutoClick-*.jar` from `mods/`. YuhCore's modid is `yuhcore`;
   leaving the old MobTracker in place makes Forge abort with a duplicate-mod error, and leaving
   AutoClick in place gives you two keybind sets and two HUDs.
2. Drop `YuhCore-2.0.0.jar` into `mods/`.
3. Launch the game and check that all 7 keys are localized in Chinese under Controls.

## Configuration

Edit `config/yuhcore.cfg` only (`mobtracker.cfg` / `autoclick.cfg` are legacy files now).

On first launch the mod migrates automatically:

- `config/mobtracker.cfg` → `config/yuhcore.cfg` (copy only, the old file is kept for rollback);
- `config/autoclick.cfg` interval / interval index / HUD flag → the new `clicker` section;
- a `config/yuhcore-migrated` marker is written afterwards. **To reset your config**, delete both
  `yuhcore.cfg` and that marker — otherwise the next launch re-migrates the old values
  (which is exactly what the marker is for);
- migration failures never block startup: they log a WARN and fall back to defaults.

Mob presets still live in `config/mobtracker-presets.json` — renaming it would silently lose
existing presets, so it keeps the historical name.

| Section | Contents |
|---|---|
| `general` | radius, mob category / whitelist, box & line, HUD flags, follow, anchor |
| `clicker` | `intervalTicks`, `intervalIndex`, `showHud` |

## Auto-follow

No chat commands. If the client's Baritone exposes `IFollowProcess.follow(Predicate<Entity>)`, the
mod passes a prebuilt predicate straight to its A\*. Otherwise it falls back to a simple
"walk straight + auto jump". Returning to the anchor prefers Baritone's goto API the same way.

## Building from source

```bash
JAVA_HOME=<jdk8 path> ./gradlew clean build   # -> build/libs/[雨模组][雨核]YuhCore-2.0.0.jar
JAVA_HOME=<jdk8 path> ./gradlew distJar       # release: build/dist/YuhCore-2.0.0.jar (ASCII name)
```

`compileJava` is not a deliverable: use `build` (it runs reobfJar), otherwise the jar keeps MCP
names and the game dies with `NoSuchMethodError`.

## v2.0.0 changelog

- Renamed: package `com.example.yuhcore`, modid `yuhcore`, artifact `[雨模组][雨核]YuhCore`;
- Auto clicker merged in (auto left / auto right / hold right / cycle interval);
  **all chat feedback removed — HUD only**;
- Keybinds trimmed from 5 to 7: dropped "open presets" and "return to anchor";
  all keys share one `雨核 YuhCore` category;
- Language files switched from `.json` to `.lang` (the only format 1.12.2 actually loads);
- HUD merged into a single draw call and a single y cursor, fixing the overlapping status lines;
- Config merged into one `Configuration`; the 17 legacy keys keep their names for 1:1 migration;
- Removed the standalone `AutoClick` mod class and its own config I/O (two `Configuration`
  instances pointing at the same file overwrote each other).
