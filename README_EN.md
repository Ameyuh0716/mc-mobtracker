# Mob Tracker

[中文](README.md) | English

A Minecraft **1.12.2 Forge client-side mod** that scans nearby mobs, draws 3D highlight boxes,
a line to each target and a HUD, and can hand the hunt to the client's built-in **Baritone**
A\* pathfinder.

This is designed for modded clients that ship Baritone (WWE / Inertia style). On those clients
`#follow entity <id>` crashes with `NoSuchFieldError: field_191308_b`. This mod never sends a
chat command and never resolves entity names — it reflects into Baritone's official
`IFollowProcess.follow(Predicate<Entity>)` API and passes a prebuilt predicate straight to its
pathfinder.

**Client-only. It sends no chat commands and the server does not need to be modified.**

> **Current version: `1.3.0`**. The HUD now shows each mob's custom name first (the individual
> name an RPG server gives each spawn) with the vanilla entity type in parentheses, e.g.
> `Elite Skeleton (Skeleton)`. Back up `config/mobtracker.cfg` before upgrading.

| Item | Value |
|---|---|
| Version | 1.3.0 |
| Minecraft | 1.12.2 |
| Loader | Forge 14.23.5.2854 / 2860 |
| Side | Client only |
| Hard dependencies | None (Baritone is optional) |

---

## Contents

- [Features](#features)
- [Keybinds](#keybinds)
- [Installation](#installation)
- [Configuration](#configuration)
- [How auto-follow works](#how-auto-follow-works)
- [HUD states](#hud-states)
- [Building from source](#building-from-source)
- [Project structure](#project-structure)
- [Changelog](#changelog)
- [FAQ](#faq)
- [Notes](#notes)

---

## Features

- **Nearby mob scanning**: rescans every 4 ticks (~0.2 s), sorted by distance
- **3D tracking boxes**: wireframe bounding boxes, adjustable color, visible through blocks
- **Target lines**: a line from the player's eye to each target's center
- **Info HUD**: target count, radius, follow status, and the nearest 8 targets with name / distance / health; the name prefers the mob's custom name (common on RPG servers) with the vanilla type in parentheses
- **Category filter**: all / hostile / neutral & passive / custom whitelist
- **Smart whitelist**: matches registry names, `modid:name`, localized names and class names, case-insensitive
- **Auto-follow**: uses Baritone's A\* pathfinding when available (obstacle avoidance, step-up,
  background pathing); switches to built-in swimming follow for water targets; falls back to a
  simple built-in follow without Baritone
- **Sticky follow**: opening chat, losing window focus or the target briefly leaving the scan
  radius do not interrupt pathing. Only `G` or player death stops it
- **Anchor Mode** (on by default): pressing `G` records your current position as the "spawn
  point" and locks onto the nearest mob **inside the anchor radius**. Once that target is killed
  or disappears, the mod walks back to the anchor — using Baritone `goto` where possible — then
  picks a new target. A target that runs outside the radius is still chased until it dies, which
  avoids the "chase to the edge → go home → chase again" loop. This replaces the old
  player-centered tracking radius
- **Visual mob picker**: a grid of every registered mob (spawn-egg icons), click to select,
  searchable, with tooltips — no more typing registry names by hand
- **Mob presets**: save the mobs you want to farm as a named preset (as many as you like) and
  switch the whole set in one click; manage them in-game (apply / overwrite / rename / delete)
- **Config GUI**: press `O` in game to tweak settings with live preview; **Save** persists,
  **Cancel** rolls everything back

---

## Keybinds

| Key | Action | Language key |
|---|---|---|
| `G` | Toggle tracking (first press also sets the anchor) | `key.mobtracker.toggle` |
| `O` | Open the config GUI | `key.mobtracker.config` |
| `H` | Set current position as the anchor (also available as a GUI button) | `key.mobtracker.anchor` |
| `J` | Return to the anchor immediately | `key.mobtracker.recall` |
| `P` | Open the mob preset screen | `key.mobtracker.presets` |

All of them are registered under **Options → Controls → Mob Tracker** and can be rebound.
`H` / `J` only work while tracking is on.

---

## Installation

1. Use **Forge 1.12.2** (14.23.5.2854 or 2860)
2. Put `mobtracker-1.3.0.jar` into `.minecraft/mods`
3. Launch the game, join a world, press `G` to start tracking and `O` for config

> `mobtracker-1.3.0.jar` in the repository root is the ready-to-install build (also attached to
> the Releases). You can also [build it yourself](#building-from-source).

---

## Configuration

### Mob presets

Press `P` (or use **Presets▸** in the config GUI) to manage named whitelists:

- **Save as preset** stores the current whitelist, category and max targets under a name
- **Apply** switches the whole set back, the header always shows the active preset
- **Overwrite** saves the edited whitelist into the selected preset
- **Rename / Delete** operate on the selected preset
- Presets live in `config/mobtracker-presets.json`, one preset per line, tab separated:
  `name <TAB> whitelist <TAB> category <TAB> maxTargets`

> Actions in the preset screen are written to disk immediately; picking a preset from the mob
> picker's quick bar only merges it into the current selection and still needs **Save** in the
> config GUI.

Press `O` in game. Changes are **previewed live** (rendering and follow behavior update immediately):

- **Save and Close** (or `Enter`) writes `config/mobtracker.cfg`
- **Cancel** (or `ESC`) restores every value to what it was when the GUI opened, without writing

Everything can also be edited directly in `config/mobtracker.cfg`.

### Settings

| Setting | Default | Range | Notes |
|---|---|---|---|
| Anchor radius | `16` blocks | 1 – 128 | Slider in the GUI, minimum 1. Mobs are searched around the anchor; with Anchor Mode off this falls back to the player |
| Mob category | All | All / Hostile / Neutral-passive / Custom whitelist | Cycle with a button |
| Custom whitelist | `cow,zombie,skeleton,creeper` | Comma separated | Only used in whitelist mode |
| Select mob ▸ | — | Button | Opens the visual mob picker |
| Tracking boxes | On | On / Off | Draw bounding boxes |
| Target lines | On | On / Off | Draw player → target lines |
| Info HUD | On | On / Off | Off leaves a single status line |
| Box color | Cyan | Cyan / Red / Green / Yellow / Magenta / White | Lines use a gradient: cyan at the player, chosen color at the target |
| Max targets | `32` | 8 – 128 (step 8) | Nearest N targets |
| Stop distance | `1.8` blocks | 1.0 / 1.2 / 1.5 / 1.8 / 2.0 / 2.5 / 3.0 / 4.0 | Built-in follow only; Baritone uses `followRadius` |
| Auto-follow | On | On / Off | Off draws boxes without moving |
| Auto-jump | On | On / Off | Built-in follow only; Baritone handles jumping itself |
| Anchor Mode | On | On / Off | Return to the spawn point after a kill, then resume hunting |
| Set anchor here | — | Button | Sets the anchor to the player's position (same as `H`) |

### Config-file-only settings

| Key | Default | Notes |
|---|---|---|
| `followRotationSpeed` | `12.0` | Max degrees per tick for built-in turning. Lower = smoother, higher = snappier |
| `boxColor` | `0x00FFFF` | Any `0xRRGGBB` (GUI only offers six presets) |
| `mobCategory` | `0` | `0`=all `1`=hostile `2`=neutral/passive `3`=custom whitelist |
| `anchorReturnDistance` | `2.5` | How close counts as "home"; resumes hunting on arrival |
| `hudNameColors` | `true` | Keep the `§` colour codes in RPG mob names on the HUD. `false` renders them plain white |

### Whitelist syntax

`customWhitelist` is comma separated (a Chinese comma `，` works too). Each entry is
normalized: lowercased, namespace prefix stripped, spaces removed. All of these match a chicken:

```text
chicken, Chicken, minecraft:chicken, 鸡
```

Matching tries **registry name → localized display name → simple class name** (with the
`Entity` prefix removed), so modded mobs work with either `modid:name` or a class name such as
`iceandfire:fire_dragon` / `FireDragon`.

> An empty whitelist means whitelist mode tracks nothing.

### Visual mob picker

The `选择生物▸` button next to the whitelist opens a picker:

- Grid of every registered mob in 1.12.2, using its **spawn egg** as the icon, sorted by localized name
- **Click** to toggle (gold border + enchantment glow), **scroll wheel** to page, plus a scrollbar
- **Hover** shows localized name / registry name / selected state
- The search box filters by localized name or registry name as you type
- **Clear** unchecks everything; **Save & Back** writes the result into the whitelist
- Hand-typed entries that cannot be mapped to a registered mob are preserved as-is
- Saving automatically switches the category to **Custom whitelist**; otherwise the list has no effect

> The picker only edits pending config. Return to the config GUI and press **Save and Close** to
> persist; **Cancel** rolls back the picker selections too.

### Example config

`config/mobtracker.cfg` (Forge standard format; restart or reopen the GUI to apply manual edits):

```cfg
# Configuration file

general {
    # Tracking radius in blocks (minimum 1)
    D:trackingRadius=16.0

    # 0=all, 1=hostile, 2=neutral/passive, 3=custom whitelist
    I:mobCategory=0

    # Comma separated entity IDs, used when mobCategory=3
    S:customWhitelist=cow,zombie,skeleton,creeper

    B:renderBox=true
    B:renderLine=true
    B:showHud=true

    # Box color in 0xRRGGBB format (stored as a decimal integer)
    I:boxColor=65535

    I:maxTargets=32
    B:autoFollow=true
    D:followStopDistance=1.8
    B:autoJump=true
    D:followRotationSpeed=12.0
}
```

---

## How auto-follow works

The logic lives in [`AutoFollow.java`](src/main/java/com/example/mobtracker/AutoFollow.java)
and switches between four paths.

### 1. Baritone pathfinding (preferred, land targets)

[`BaritoneBridge.java`](src/main/java/com/example/mobtracker/BaritoneBridge.java) reflects into
`baritone.api.BaritoneAPI`, obtains `getFollowProcess()`, then uses the interface methods
`follow(Predicate<Entity>)`, `cancel()` and `isActive()` on `IFollowProcess`.

- Interface signatures are used so an obfuscated implementation class cannot break `getMethod`
- The predicate version reuses this mod's type/whitelist filter and **never resolves entity
  names**, avoiding the `NoSuchFieldError: field_191308_b` crash of `follow entity`
- `follow` is called only when tracking starts or the locked target changes, so pathing is not
  reset every tick
- In Anchor Mode the predicate is locked to `entity == lockedTarget`, so Baritone cannot switch
  mobs by itself
- A\* pathing, obstacle avoidance, jumping and step-up are entirely Baritone's

Stop distance is Baritone's own `followRadius` setting (default 2 blocks); the GUI's stop
distance only affects the built-in follow.

The same reflection chain also exposes **goto for the return trip**:
`getCustomGoalProcess()` → `ICustomGoalProcess.setGoalAndPath(Goal)` (older versions fall back
to `setGoal` + `path`), with a `GoalNear(x, y, z, range)` goal whose range comes from
`anchorReturnDistance`. Goto and follow are separate Baritone processes and are mutually
exclusive: follow is cancelled before goto starts, and `onLostControl()` clears the custom goal
on arrival so it cannot suppress follow afterwards.

### 2. Built-in swimming follow (water targets)

Baritone 1.12.2 does not actively dive: `okIfWater` only affects building checks and
`assumeWalkOnWater` means "assume walking on water". It also stops when the player enters water.
So when **the player is in water** or **the nearest target is aquatic**, the mod cancels Baritone
and uses the built-in follow:

- Automatically sinks / surfaces based on target depth, without crouching (crouching reduces
  horizontal speed to 25% in 1.12.2)
- Disables auto-jump underwater
- Switching back to Baritone happens automatically once both are on land

### 3. Built-in simple follow (fallback)

Used when Baritone is absent or its API is incompatible:

- Replaces `player.movementInput` with a custom `FollowInput` that steers toward the target
- Turn rate is capped by `followRotationSpeed`
- Stops within the configured stop distance for easy melee
- After 8 ticks without movement it side-steps; longer stalls and higher targets trigger a jump
- Restores the player's original `MovementInput` when tracking stops

### 4. Anchor Mode: return to spawn after a kill

[`AnchorManager.java`](src/main/java/com/example/mobtracker/AnchorManager.java) runs a
`IDLE → FOLLOW → RETURNING → FOLLOW` state machine:

1. The first `G` press (or `H`, or the GUI button) records the player's position as the spawn point
2. `EntityTracker` scans around the **anchor** instead of the player (with Anchor Mode off it
   scans around the player). In `FOLLOW` it picks the nearest eligible mob from the same `tracked`
   list used by the HUD and **locks** it, so the highlighted and chased mob are identical
3. Every tick the locked target is checked: `isDead`, removed from the world (absent from
   `loadedEntityList`) or a dimension change counts as killed / gone → `RETURNING`
4. `RETURNING` cancels Baritone follow and issues one `setGoalAndPath(GoalNear)` goto, letting
   Baritone's A\* walk back around walls, doors, ladders and ditches. Underwater it uses the
   built-in `FollowInput` instead, since Baritone will not dive
5. Arrival radius is `anchorReturnDistance` (default 2.5, minimum 1). On arrival the state goes
   back to `FOLLOW` and `stopGoTo()` clears the custom goal, preventing "home but not hunting"
6. Fallbacks: if Baritone gives up, stalls for 10 seconds, times out (15 s + 0.4 s per block),
   or the player enters water, goto is stopped and the built-in straight-line movement finishes
   the trip. Goto is not retried during that return, avoiding jitter at a stuck point

The anchor radius only decides **which mobs can be selected**: an un-locked mob outside the circle
is ignored, but a **locked** target is chased until death or removal, even outside the circle.
Press `J` to return manually; pressing `H` or the GUI button re-anchors at your current position
and resumes immediately. Changing dimensions discards the old anchor.

With Anchor Mode off, behavior is identical to the old version: `tracked` only feeds HUD / boxes
and Baritone uses the wildcard predicate.

### Sticky follow

`wantFollow` depends on only three things: `G` is on, `autoFollow` is on, and the player is alive.
The following transient states are **deliberately ignored** because they would kill Baritone's path:

| Ignored condition | Reason |
|---|---|
| GUI / chat open | Baritone supports background pathing; keep hunting with your inventory open |
| Window focus | Same as above |
| Empty `EntityTracker.tracked` | Targets briefly leave the scan radius, but the Baritone predicate searches the whole world on its own (in Anchor Mode it uses the locked target, and with no target the player simply waits at the anchor) |

Only pressing `G` or dying actually calls `cancel()` and restores manual control.

---

## HUD states

The first HUD line looks like
`[Tracking] 3 targets · Anchor radius 16 blocks · Baritone pathing · Anchor 7.3 blocks`
(with Anchor Mode off it shows just "Radius"):

| State | Meaning |
|---|---|
| `Baritone pathing` (green) | Baritone connected, A\* chasing a land target |
| `Baritone returning` (green) | Return trip also handled by Baritone goto |
| `Straight return` (green) | Goto unavailable / abandoned / player in water; built-in movement is used |
| `Swimming follow` (green) | Player or target in water, built-in follow with diving |
| `Simple follow` (green) | No Baritone detected; built-in straight-line follow |
| `Display only` (red) | Auto-follow off, only boxes and lines are drawn |
| `[Returning: Target killed]` (yellow) | Target ended, walking back to the spawn point |
| `Anchor 7.3 blocks` (gold) | Distance to the anchor (Anchor Mode on) |

With the HUD off, only the one-line status is drawn. The target list shows the nearest 8 entries as
`custom name (vanilla type)  distance m  HP current/max`, for example
`Elite Skeleton (Skeleton)  8.4m  HP 20/20`; mobs without a custom name show only the type name.
The locked target in Anchor Mode has a green `[Lock]` marker.

---

## Building from source

Requires **JDK 8**. The project ships a Gradle 4.9 wrapper and ForgeGradle 3 configuration.

```bash
# macOS / Linux
./gradlew build

# Windows
gradlew.bat build
```

Output: `build/libs/mobtracker-1.3.0.jar`

> The first build downloads the Gradle distribution, Forge and MCP mappings and needs a network
> connection. Set `JAVA_HOME` to a JDK 8 install; newer JDKs cannot compile this ForgeGradle 3
> project.

For a development client with the mod already installed:

```bash
./gradlew runClient
```

---

## Project structure

```text
src/main/java/com/example/mobtracker/
├── MobTracker.java        # @Mod entry point, registers config and proxies
├── KeyBindings.java       # G / O / H / J registration and handling
├── Config.java            # config/mobtracker.cfg read/write
├── EntityTracker.java     # Scan, filter and sort targets every 4 ticks
├── AutoFollow.java        # Follow dispatch + built-in FollowInput + goto state
├── AnchorManager.java     # Anchor Mode state machine
├── BaritoneBridge.java    # Reflection into Baritone follow / goto API
├── RenderHandler.java     # 3D boxes / lines / HUD
├── GuiConfigScreen.java   # In-game config GUI (live preview + save / cancel)
├── GuiMobSelector.java    # Visual mob picker (spawn-egg grid)
└── proxy/                 # Client / server proxies
```

---

## Changelog

### v1.3.0

- **Mob presets**: save the selected mobs as a named preset and switch the whole set (whitelist +
  category + max targets) in one click
- New key `P` opens the preset screen
- New **Presets▸** entry in the config GUI, showing the active preset name (or "unsaved changes")
- Quick preset bar on top of the mob picker merges a whole preset into the current selection
- Mob picker cells use a shorter row height so more mobs fit on screen
- Fixed the category button showing a stale label after returning from a child screen

### v1.2.1

- Anchor mode: after the locked target dies the player walks back to the anchor and keeps hunting
- HUD names keep `§` colour codes (disable with `hudNameColors`)

### v1.2.0

- **HUD target names now read `custom name (vanilla type)`**: RPG servers give every spawn its own
  name, and the old build only showed the entity type, so you could not tell which mob you were
  chasing. The mob's own name is shown first, with the vanilla type in parentheses, e.g.
  `Elite Skeleton (Skeleton)`
- `§` colour codes are kept as-is, so a name like `Fallen | Wraith` (white first half, cyan second
  half) keeps the same colours on the HUD as above the mob's head; set `hudNameColors` to `false`
  to render names plain white. A lone trailing `§` is stripped so a truncated name cannot bleed
  colour into the distance/health that follows; the parentheses are skipped when the name is empty
  or identical to the type name
- The vanilla type name still resolves as built-in Chinese name → `zh_cn` language file → client
  language → registry name, so Chinese names also appear on English clients
- Whitelist matching, category filtering and follow logic are untouched; whitelisting by Chinese
  name or registry name behaves exactly as before

### v1.1.1

- **Performance**: the whitelist is now cached by its source string. Previously Baritone's
  predicate called the matcher for every entity in the world, splitting the string and building a
  new `HashSet` each time — the main cause of frame-rate collapse after long sessions
- **Performance**: Baritone freelook reflection fields are resolved once instead of walking
  `Class.forName` + `getMethod` + `getField` every tick
- **Performance**: tracking boxes now take camera-space offsets instead of allocating two
  `AxisAlignedBB` objects per target per frame; the HUD no longer calls `String.format` per frame
- **Performance**: spawn-egg `ItemStack`s are cached, the entity-gone check runs every 16 ticks
  instead of 4, and GUI buttons no longer accumulate on window resize
- **Fix**: internal version string was left at `1.0.5`; now synced to `1.1.1`

### v1.1.0

**Anchor Mode**
- New Anchor Mode (on by default): the first `G` press records your spawn point; the nearest mob
  inside the anchor radius is locked and hunted; after a kill or disappearance the mod walks back
  and resumes hunting
- The config GUI replaces "Tracking radius" with "Anchor radius", plus an Anchor Mode toggle and
  a "Set anchor here" button
- New keys `H` (set anchor) and `J` (return now)
- Return trips prefer Baritone goto (`GoalNear`, can navigate around walls and doors), falling
  back to built-in movement on water, path failure, stalls or timeout
- Old anchors are discarded on dimension change

**Consistency fixes**
- The Baritone predicate is locked to the current target, so the HUD and the chased mob match
- Follow / goto cancellation clears leftover paths and input overrides, avoiding two control
  layers fighting each other
- Keybinds no longer fire while a GUI or chat is open

### v1.0.6

- Pinyin fuzzy search in the mob picker (`ni` → cow, `tkl` → iron golem, `dxzz` → cave spider)
- Full pinyin, initials and substring matching, plus English / Chinese search
- Fixes underwater follow speed and Chinese name display

### v1.0.5

- Fixed "land crawl / water creep": crouching was cutting horizontal speed to 25%; vertical
  motion is now controlled directly and swimming sprints
- Fixed Chinese display names for mobs such as `villager_golem`
- Smooth camera behavior in free-look mode

### v1.0.3

- Water tracking: switches to built-in swimming follow when the player or target is in water
- Squids are now detected in the neutral/passive category
- Smooth per-frame camera interpolation and free-look follow
- Chinese search, Chinese whitelist entries and Chinese HUD names

### v1.0.2

- Mob picker layout fixes, click-through fixes, cave spider matching
- Sticky follow: chat, focus loss and brief scan-radius exits no longer interrupt Baritone

### v1.0.1

- Added the visual mob picker
- Fixed config GUI **Cancel** not actually rolling back

### v1.0.0

- First release: nearby mob scanning, 3D boxes, target lines, HUD, category filter / whitelist,
  Baritone `follow(Predicate)` and built-in fallback follow

---

## FAQ

**Q: Pressing G does nothing.**
Make sure you are in a world (not the main menu or server list), and check
**Options → Controls → Mob Tracker** for key conflicts. An open chat input consumes the key.

**Q: It says "Straight return" instead of using Baritone.**
Three cases fall back to built-in movement: no Baritone / `ICustomGoalProcess` reflection failed;
the player entered water during the return (Baritone will not dive); or goto was judged stuck /
timed out (10 s without progress, or 15 s + 0.4 s per block). The first two leave a reason in
`logs/latest.log` under `[MobTracker-Baritone]`. The third is a safety measure and goto is not
retried during that return, to avoid jitter at a stuck point.

**Q: HUD says "Simple follow" but Baritone is installed.**
`baritone.api.BaritoneAPI` reflection failed due to a version difference or stripped API.
`logs/latest.log` contains the reason under `[MobTracker-Baritone]`. The built-in follow only
moves in straight lines and can get stuck in complex terrain.

**Q: Tracking boxes do not show.**
Check in order: `G` is on, radius is not too small, the mob category filter is not excluding the
target, and `renderBox` / `renderLine` are enabled in config.

**Q: A whitelist entry does not match.**
Make sure the category is set to **Custom whitelist**. Prefer the registry name from F3 hover,
or the exact localized name.

**Q: The radius was reset to 16 although I set 48.**
Versions before 1.0.0 defaulted to 48; v1.0.0 migrated that old default to 16 once
(`radiusMigratedV2` flag). Values you set manually are never overwritten.

**Q: Keys do nothing while following.**
Auto-follow overrides movement input. Press `G` to stop tracking; this also calls `cancel()` on
Baritone and restores manual control.

**Q: A mob is missing from the picker.**
The picker lists only registered `EntityLivingBase` entries (excluding players). Try a partial
registry name (`dragon`) or part of the localized name.

**Q: I adjusted the GUI but ESC reverted everything.**
`ESC` and **Cancel** are real rollbacks. Use **Save and Close** or `Enter` to keep changes.

---

## Notes

- This is a **client-side mod**; the server needs nothing installed. It only affects your own
  display and movement.
- Some servers treat highlighting other entities or automatic movement as cheating. Read the
  server rules before using auto-follow or anchor mode; use at your own risk.
- Boxes use vanilla entity bounds; modded mobs with unusual hitboxes may look oversized or small.
- The scan volume is a cube (± radius on X/Y/Z), not a sphere. It is centered on the anchor with
  Anchor Mode on, on the player with it off.
- Only `EntityLivingBase` is tracked and **other players are skipped**, so PVP targets are never
  highlighted.
- OptiFine / shaders are not specially adapted. Boxes use `RenderWorldLastEvent` with depth
  testing disabled, so shader packs may draw over the lines or shift their colors.
- Anchors are not persisted: rejoining, restarting or changing dimensions requires setting one
  again with `G` or `H`.
