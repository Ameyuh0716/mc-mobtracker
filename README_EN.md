# YuhCore

[中文](README.md) | English

A Minecraft **1.12.2 Forge client-side mod** that merges two tools into one jar: a mob tracker
and an auto clicker.

- **Tracking**: scans nearby mobs, draws 3D highlight boxes, a line to each target and a HUD,
  and can hand the hunt to the client's built-in **Baritone** A\* pathfinder;
- **Anchor**: remembers your spawn point when tracking starts, returns there automatically after
  the locked target dies;
- **XP**: XP-per-minute HUD (total XP ÷ active in-world time), reset with `/expclear`;
- **Damage**: damage-per-second HUD (total damage ÷ active in-world time); `/expclear` clears both;
- **Clicker**: auto left click / auto right click / hold right button, five intervals
  (0.5s / 1s / 2s / 5s / 10s), with its state shown in the *same* HUD block.

**Client-only.** It sends no chat commands and the server does not need to be modified.
The clicker prints nothing to chat — its state lives in the HUD only.

> **Current version: `2.2.0`** — 2.0.0 merged `MobTracker` and `AutoClick`; 2.1.0 fixed the inflated
> XP rate after joining and added damage-per-second tracking; 2.2.0 adds a combat-window
> attribution mode so skill / DoT damage is no longer dropped.

| Item | Value |
|---|---|
| Version | 2.2.0 |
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
每秒钟伤害: 12.34（+8）
自动左键 1s
自动右键 1s
间隔 1s
3 个目标 · 半径 16 格 · 简易跟随中
精英骷髅（骷髅）  3.2m  HP 20/20
...
```

The clicker lines are red and only occupy rows while the clicker is actually running — and they stay
visible when tracking is off.

**Damage per second** = total damage ÷ total active seconds (a paused single-player world does not count;
AFK time still counts towards the denominator, so the number fades naturally after a long break).
Like XP, it is only tracked on the target you are actually hitting. Two known limitations:

- **Overkill is not counted**: the client only sees the health the server syncs, so the excess of the
  killing blow (a 30-damage hit on a 20 HP mob) is recorded as 20;
- **AOE / your own TNT is counted**: splash damage carries no owner information, so it is included
  as long as it happens inside the attribution window.

### Attribution modes

The client cannot know *who* dealt a hit, so it combines health diffs with attribution evidence.
`dmgAttributionMode` selects between two levels:

| Mode | Rule | When to use |
|---|---|---|
| `0` strict | Crosshair on the target + attack key (5 ticks), or bow drawn + crosshair on the target (30 ticks) | Melee / bow only; never absorb ally damage |
| `1` combat window (default) | Everything in strict, plus: any target that is still inside the combat window (`dmgCombatWindowTicks`, default 100 ticks = 5 s) and within `dmgCombatRange` (default 24 blocks) counts its health loss as yours | Skill / spell / DoT builds; single player or small-scale farming |

The combat window covers skill/spell damage, the remaining DoT ticks, reaction/counter damage and the
finishing blow on a target being chased in front of you. It cannot cover: a target you never directly
attributed (the first skill hit needs that one crosshair+attack marking, or the target must already be
inside the window), minion/pet damage, or anything beyond `dmgCombatRange`.

**Cost**: when several players hit the same target, their damage is credited to you (irrelevant in
single player). Set `dmgAttributionMode` to `0` if that matters.

`/expclear` now clears **both** stats (XP and damage — it never touches your real level), so there is
no separate `/dmgclear`.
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
2. Drop `YuhCore-2.2.0.jar` into `mods/`.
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
| `general` | radius, mob category / whitelist, box & line, HUD flags (`showHud` / `xpHud` / `dmgHud` / `dmgHudColor`), damage attribution (`dmgAttributionMode` / `dmgCombatWindowTicks` / `dmgCombatRange`), follow, anchor, auto-clear on join (`autoClearOnJoin` / `xpJoinedServers`) |
| `clicker` | `intervalTicks`, `intervalIndex`, `showHud` |

The four new `general` keys in 2.1.0:

| Key | Default | Meaning |
|---|---|---|
| `dmgHud` | `true` | Show the damage-per-second line |
| `dmgHudColor` | `1114112` (`0xAA0000`) | Damage line color, `0xRRGGBB` |
| `autoClearOnJoin` | `true` | Auto-clear stats on the first join of each server / world |
| `xpJoinedServers` | empty | Server keys already auto-cleared, comma separated (editing it only re-triggers a clear) |

The three new `general` keys in 2.2.0:

| Key | Default | Meaning |
|---|---|---|
| `dmgAttributionMode` | `1` | `0` = strict (crosshair + attack/bow), `1` = combat window (see above) |
| `dmgCombatWindowTicks` | `100` | Combat window length in ticks, clamped to 20~600 |
| `dmgCombatRange` | `24.0` | Combat window radius in blocks, clamped to 4~48 |

## Auto-follow

No chat commands. If the client's Baritone exposes `IFollowProcess.follow(Predicate<Entity>)`, the
mod passes a prebuilt predicate straight to its A\*. Otherwise it falls back to a simple
"walk straight + auto jump". Returning to the anchor prefers Baritone's goto API the same way.

## Building from source

```bash
JAVA_HOME=<jdk8 path> ./gradlew clean build   # -> build/libs/[雨模组][雨核]YuhCore-2.2.0.jar
JAVA_HOME=<jdk8 path> ./gradlew distJar       # release: build/dist/YuhCore-2.2.0.jar (ASCII name)
```

`compileJava` is not a deliverable: use `build` (it runs reobfJar), otherwise the jar keeps MCP
names and the game dies with `NoSuchMethodError`.

## v2.2.0 changelog

- New "combat window" attribution mode (`dmgAttributionMode=1`, default): strict mode (crosshair +
  attack key / bow) dropped skill, spell and DoT damage; now any target still inside the combat
  window (`dmgCombatWindowTicks`, default 100 ticks) and within `dmgCombatRange` (default 24 blocks)
  has its health loss credited to you;
- Cost: on multiplayer bosses you absorb your team-mates' damage; switch to `dmgAttributionMode=0`
  for strict behaviour;
- The health-diff sampling (`sampleHealth`) and the direct-attack windows (5 ticks melee / 30 ticks
  bow) are unchanged.

## v2.1.0 changelog

- Fixed the permanently inflated XP-per-minute after joining / reconnecting: `SPacketSetExperience`
  is re-sent asynchronously and the old code added the whole re-sync as real gain (add-only, never
  subtracted). The first 60 ticks after joining now only align the baseline;
- Timing switched from wall clock to **active in-world time** (`System.nanoTime()` monotonic
  accumulation, only on in-world ticks, each tick capped at 5 s), so offline time no longer
  dilutes the rate;
- New **damage-per-second** HUD line (`每秒钟伤害: 12.34（+8）`) built from health diffs plus an
  attack-attribution window (5 ticks melee / 30 ticks bow) — client-side only, works on multiplayer
  servers;
- Active time excludes single-player pause; XP deltas are accumulated signed (floored at 0), which
  also kills the double-counting after death / plugin level resets;
- `/expclear` clears both XP and damage; stats are **auto-cleared silently on the first join of each
  server / world** (no chat output at all), and the server key is host-only so a proxy lobby → game
  server switch does not re-trigger it;
- HUD got a screen-height clamp so it no longer draws off-screen on low resolutions with a large
  GUI scale.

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
