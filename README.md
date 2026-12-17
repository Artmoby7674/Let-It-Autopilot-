# Let it Walk! Autopilot

An addon for **Let it Walk!** (NeoForge 1.21.1). It adds an autopilot block that links to a Walker Core and
steers the walker by feeding it the same inputs the pilot controls use.

## Features

- **Autopilot block**: a single 1x1x1 block, craftable. It links to a Walker Core next to it.
- **HUD** opened by right-clicking the block. Tabs (Mode, Behavior) sit in a list beside the options of the active tab.
  Right-click switches tab, scroll picks an option, and both lists scroll smoothly and fade.
- **Keeps a distance of 1/3 of the walker's size** from its target, so bigger walkers stay further back.
- **Redstone output** on the four sides, 0-15, based on the angle to the target. With the target 45 degrees to the front-left,
  the front and left sides output 8. At 90 degrees to the right, only the right side outputs 15.
- **Natural mech spawning**: on chunk load a rare roll checks biome and block light, then places a schematic in the
  air with a 2-block clear margin and assembles it immediately.
- **Reputation**: each mech fight raises a player's reputation. Size class 8 needs a nearby player at or above the
  threshold, so running away never unlocks it.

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
