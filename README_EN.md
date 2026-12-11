# YuhCore

[中文](README.md) | English

A Minecraft **1.12.2 Forge client-side mod** that merges two tools into one jar: a mob tracker
and an auto clicker.

- **Tracking**: scans nearby mobs, draws 3D highlight boxes, a line to each target and a HUD,
  and can hand the hunt to the client's built-in **Baritone** A\* pathfinder;
- **Anchor**: remembers your spawn point when tracking starts, returns there automatically after
  the locked target dies;
- **XP**: XP-per-minute HUD (total XP ÷ active in-world time), reset with `/expclear`;
- **Clicker**: auto left click / auto right click / hold right button, five intervals
  (0.5s / 1s / 2s / 5s / 10s), with its state shown in the *same* HUD block.

**Client-only.** It sends no chat commands and the server does not need to be modified.
The clicker prints nothing to chat — its state lives in the HUD only.

> **Current version: `2.1.4`** — 2.0.0 merged `MobTracker` and `AutoClick`; 2.1.1 fixed the
> permanently inflated XP-per-minute after joining / reconnecting; 2.1.2 fixed the preset module
> (multi-instance sync, clear selection/apply indicators, rename no longer requires applying first);
> 2.1.3 fixed the gain in parentheses after XP-per-minute flashing for a single frame; 2.1.4 makes
> XP-per-minute recompute once per second only.

| Item | Value |
|---|---|
| Version | 2.1.4 |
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

`/expclear` clears the XP stats only (it never touches your real level).
Stats are **auto-cleared silently on the first join of each server / world** and not cleared again on
later joins of the same one (the list lives in `xpJoinedServers` in the config).
The server key is the bare host without the port, so a BungeeCord / Velocity lobby → game-server
switch does not count as a new server and cannot clear your stats over and over.
The first 3 seconds after joining are a warm-up window: baselines are aligned, nothing is accumulated,
so the XP re-synced on join cannot push the rate up. XP deltas are accumulated **signed** (floored at
0), so XP re-earned after a death or a plugin level reset is not double-counted.

## Installation

1. **Delete the old jars first**: `[雨模组][怪物追踪]MobTracker-*.jar` and
   `[雨模组][连点器]AutoClick-*.jar` from `mods/`. YuhCore's modid is `yuhcore`;
   leaving the old MobTracker in place makes Forge abort with a duplicate-mod error, and leaving
   AutoClick in place gives you two keybind sets and two HUDs.
2. Drop `YuhCore-2.1.4.jar` into `mods/`.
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
existing presets, so it keeps the historical name. Multiple clients share this file and sync the
preset list automatically within a second (see the v2.1.2 changelog).

| Section | Contents |
|---|---|
| `general` | radius, mob category / whitelist, box & line, HUD flags (`showHud` / `xpHud`), follow, anchor, auto-clear on join (`autoClearOnJoin` / `xpJoinedServers`) |
| `clicker` | `intervalTicks`, `intervalIndex`, `showHud` |

The two new `general` keys in 2.1.x:

| Key | Default | Meaning |
|---|---|---|
| `autoClearOnJoin` | `true` | Auto-clear stats on the first join of each server / world |
| `xpJoinedServers` | empty | Server keys already auto-cleared, comma separated (editing it only re-triggers a clear) |


## Auto-follow

No chat commands. If the client's Baritone exposes `IFollowProcess.follow(Predicate<Entity>)`, the
mod passes a prebuilt predicate straight to its A\*. Otherwise it falls back to a simple
"walk straight + auto jump". Returning to the anchor prefers Baritone's goto API the same way.

## Building from source

```bash
JAVA_HOME=<jdk8 path> ./gradlew clean build   # -> build/libs/[雨模组][雨核]YuhCore-2.1.4.jar
JAVA_HOME=<jdk8 path> ./gradlew distJar       # release: build/dist/YuhCore-2.1.4.jar (ASCII name)
```

`compileJava` is not a deliverable: use `build` (it runs reobfJar), otherwise the jar keeps MCP
names and the game dies with `NoSuchMethodError`.

## v2.1.4 changelog

- XP-per-minute now recomputes **once per second**: it used to recalculate on every XP change, so the
  number jittered constantly. The rate is refreshed only every 1000 ms now, which keeps the reading
  steady. The only exception is the moment data first appears, which is computed immediately so the
  HUD does not sit on `0.00` for almost a second;
- The gain in parentheses still updates immediately on each change — it reports "what the last hit
  gave you" and should not be delayed.

## v2.1.3 changelog

- Fixed the gain in parentheses after XP-per-minute flashing for a single frame: every tick used to
  overwrite it with the current delta, and the delta is 0 on almost every tick, so the parentheses lit
  up for one frame and were wiped. It is now updated only on a real change and kept on the HUD for 3
  seconds, then collapses on its own instead of pinning a stale number;
- Level loss still shows as a negative value (`(-30)`), consistent with the net-gain basis.

## v2.1.2 changelog

- Multi-instance sync for presets: with two clients running on the same machine, presets created /
  renamed / deleted in client A show up in client B within a second (file mtime + size compared, 1s
  throttle). Writes merge the other instance's changes first, so a freshly saved preset no longer gets
  overwritten by the other client's next save. Only the preset list is synced — "Apply" in another
  client never rewrites this client's active config;
- Preset screen indicators: the applied preset shows a gold `●` with green text and a left bar; the
  selected-but-not-applied row shows a yellow `▸` with yellow text and a left bar. Applying flashes a
  green frame on that row and prints a `✔ applied` receipt at the bottom;
- Fixed the rename bug: "rename" used to create a brand-new preset from the current working area,
  which is why you had to apply a preset before renaming it. Rename now only changes the name;
- The receipt line moved above the Back button so it is no longer covered, and naming errors
  (duplicate / empty name) are visible.

## v2.1.1 changelog

- Fixed the permanently inflated XP-per-minute after joining / reconnecting: `SPacketSetExperience`
  is re-sent asynchronously and the old code added the whole re-sync as real gain (add-only, never
  subtracted). The first 60 ticks after joining now only align the baseline, and XP deltas are
  accumulated **signed (floored at 0)**, so XP re-earned after a death or a plugin level reset is not
  double-counted;
- Timing switched from wall clock to **active in-world time** (`System.nanoTime()` monotonic
  accumulation, only on in-world ticks, each tick capped at 5 s, paused single-player worlds
  excluded), so offline time no longer dilutes the rate;
- Stats are **auto-cleared silently on the first join of each server / world** (no chat output at
  all), and the server key is host-only so a proxy lobby → game server switch does not re-trigger it;
- The HUD got a screen-height clamp so the diagnostic block no longer draws off-screen on low
  resolutions with a large GUI scale.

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
