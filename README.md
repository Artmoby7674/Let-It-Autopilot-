# Let it Walk! Autopilot

An addon for **Let it Walk!** (NeoForge 1.21.1) that adds features and fixes bugs. Its main feature is an autopilot
block that links to a Walker Core and steers the walker by feeding it the same inputs the pilot controls use.

## Fixes and tweaks to Let it Walk

- **Walker size limits are configurable** (`[walker]` in `letitwalk_autopilot-common.toml`): body blocks (default
  8192, Let it Walk's own is 4096) and blocks per leg segment (default 1024, Let it Walk's own is 512).
- **Clicks work while piloting** (Pilot Controls, handheld remote or a Dashpanels panel): Let it Walk blocked every
  click while you held the controls. Now clicks are only blocked while the mouse steers (holding a limb key or the
  lean / turn key), so buttons and levers can be used.
- **Glue stays on walkers**: super glue and honey glue (Create Simulated) move onto the walker when it assembles,
  instead of being left behind in the world.
- **Swimming**: the leg stroke is no longer reversed, and feet step higher so walkers can climb out onto the shore.

## Features

- **Autopilot block**: a single 1x1x1 block, craftable. It links to a Walker Core next to it.
- **HUD** opened by right-clicking the block. Tabs (Mode, Behavior) sit in a list beside the options of the active tab.
  Right-click switches tab, scroll picks an option, and both lists scroll smoothly and fade.
- **Player ID**: shift + right-click to bind it to yourself (it glints), then right-click an autopilot with it. In
  Follow mode that autopilot follows only that player. Shift + right-click the autopilot with an empty hand to take
  the ID back out.
- **Stands still while its player rides it**: a following mech stops when the player is on or inside it, instead of
  turning in circles under them.
- **Keeps a distance of 1/3 of the walker's size** from its target, so bigger walkers stay further back.
- **Redstone output** on the four sides, 0-15, based on the angle to the target. With the target 45 degrees to the front-left,
  the front and left sides output 8. At 90 degrees to the right, only the right side outputs 15.
- **Natural mech spawning**: on chunk load a rare roll checks biome and block light, then places a schematic in the
  air with a 2-block clear margin and assembles it immediately.
  Any Create schematic works: build a mech, save it unassembled with the Schematic and Quill, and put the `.nbt` in
  `config/letitwalk_autopilot/schematics/` named `<behavior>_<feet>_<body>_<size>.nbt` (see `config/letitwalk_autopilot/guide.md`). It
  needs a Walker Core; an autopilot is added next to the core if the schematic has none.
- **World progress**: defeating wild mechs unlocks bigger ones and makes the area around the fight safe from new
  spawns; mechs that give up a chase lower it again. Progress is shared by everyone on the server.

## Requirements

- Minecraft 1.21.1, NeoForge 21.1.x
- Create 6.0.10, Sable 2.x, Let it Walk! 0.1.5

## Building

The jars for Create, Sable and Let it Walk are **not** copied into this project. The build reads them from your
modpack's mods folder. It is a personal path, so set it in your own `~/.gradle/gradle.properties` (not the
project's):

```properties
modpack_mods=/path/to/your/modpack/mods
```

Then run:

```bash
./gradlew build
```

The jar appears in `build/libs/`.

## Mech schematics

Put Create schematic files (`.nbt`) in `config/letitwalk_autopilot/schematics/`. A README is written there on first start.

File names follow `<behavior>_<feet>_<body>_<size>.nbt`, for example `aggressive_hover_spider_2.nbt`:

| Part       | Values                                                        |
|------------|---------------------------------------------------------------|
| behavior   | `passive`, `aggressive`, `cautious`, `skittish`, `guardian`   |
| feet       | optional `hover` (jet feet)                                   |
| body       | any word, for example `spider`, `biped`, `atat`               |
| size       | class 1 to 8. Higher classes are rarer and need more space    |

The schematic should contain a Walker Core and an autopilot block. The autopilot in the schematic is set to wander
with the behavior from the file name.

## Config

`config/letitwalk_autopilot-common.toml`:

- `spawn.enabled`: turn natural spawning on or off.
- `spawn.oneInChunkLoads`: roughly 1 in N chunk loads rolls a spawn. Default 600.
- `spawn.maxBlockLight`: spawn only where block light is at or below this. Default 7.
- `spawn.class8Reputation`: reputation needed for size class 8. Default 20.
- `spawn.playerRadius`: mechs only spawn within this many blocks of a player.
- `control.turnSign`: set to -1.0 if mechs turn the wrong way.

## Textures and models

- `assets/letitwalk_autopilot/textures/block/autopilot.png` is the texture (placeholder for now).
- The model is `assets/letitwalk_autopilot/models/block/autopilot.json`. Replace it with your own model.

## Status and limitations

- The project compiles against the modpack jars (`./gradlew build`). **It has not been run in-game yet.** Test it
  before relying on it.
- The turn direction and the walker's steering response are unverified. Adjust `control.turnSign` if needed.
- The `hover` flag from the file name is parsed but not used yet. Hover behavior is still to do.
- Reputation currently only gates size class 8. It does not yet make other mechs harder.
- Aggressive mechs melee nearby players only. Let it Walk! has no weapons.
