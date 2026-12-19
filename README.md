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
- **Honey-glued legs**: Let it Walk builds a leg from every block touching it, so legs built side by side merge.
  Cover a leg piece with honey glue (Create Simulated), including the block its joint faces, and that piece is
  exactly the glued blocks: the body and the other legs leave them alone. Unglued legs assemble as before.
- **Copycats+ schematic crash**: placing a schematic (or anything Create moves) with a Copycat Board that carries a
  stray material label (like "top", left from another copycat shape) crashed the game. Unknown labels are now kept.
- **Huge particles pass through walkers**: Sable checks a cube as big as a particle's largest side against every
  sub-level it touches, each tick, so WariumCE's smoke screens (45 blocks tall) froze the game when they drifted into
  a walker. Particles over 2 blocks now ignore sub-levels.
- **Swimming**: the leg stroke is no longer reversed, and feet step higher so walkers can climb out onto the shore.
- **Diving**: hold the lower-body key for half a second while swimming and the walker sinks, then walks on the
  bottom. Jump back up to the surface and it swims again. (`[walker] diving`)
- **Water stays on walkers**: water placed on a walker no longer vanishes when the walker rescans its blocks.
- **Gentler self-righting**: the body turns back level more softly (`[walker] rightingStrength`, 2.5; Let it Walk
  uses 4.0).
- **Hanging legs swing**: a leg that isn't touching the ground swings under its own weight as the body moves
  (`[walker] hangingLimbSwing`).
- **Parked legs hold still**: once a parked walker has lowered its body and every leg is planted, the legs stop
  moving until it is unparked (`[walker] freezeParkedLegs`).

## Features

- **Autopilot block**: a single 1x1x1 block, craftable. It links to a Walker Core next to it.
- **HUD** opened by right-clicking the block. Tabs (Mode, Behavior, Gun Override) sit in a list beside the options of the active tab.
  Right-click switches tab, scroll picks an option, and both lists scroll smoothly and fade.
- **Player ID**: shift + right-click to bind it to yourself (it glints), then right-click an autopilot with it. In
  Follow mode that autopilot follows only that player. Shift + right-click the autopilot with an empty hand to take
  the ID back out.
- **Stands aside for a pilot**: while a player is on the walker's controls (pilot controls or a remote), the autopilot
  does nothing and leaves the walker to them, whatever its mode. Its guns stop too, unless the Gun Override tab is On
  (Off by default).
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

## Courier Ant

A small six-legged mob that tidies up loose Create packages. Place it from the Courier Ant item on any floor, wall
or ceiling. Shift + right-click it to type the address of its home frogport. It then picks up packages lying on the
ground (within 32 blocks), carries them on its back and puts them into that frogport (within 64 blocks), climbing
walls and ceilings on the way. Right-click it with an empty hand to pick it back up; it keeps its address. The legs are
procedural: each foot stays planted and steps in an alternating tripod gait. Ranges and speed are in the
`[courier_ant]` config section.

It also walks on Sable structures (ships, walkers): it rides along when they move, and steps between the ground and a
structure when its package, frogport or player is on the other one. When idle it looks around: at its player, at
spots nearby, or "observes" something with a little up-and-down nod; its legs step to follow the turn. The legs and
looking are animated on the client only.

## Weapons (in progress)

- **Gun Swivel**: a one-axis turret bearing. On a walker or ship it splits; the top and everything built on it turns on a motor.
- **Ammo Container**: merges like a vault (1x1 up to 3 long, 2x2 up to 5 long). Holds walker rounds and WariumCE ammo.
- **Aim marker**: in third person, `> ° <` is the goal for your guns while you pilot a walker: where you look, but
  moving only the ways the walker's gun swivels allow between them, relative to its body. No swivels: straight ahead.
  Only side-to-side swivels: side to side only. Only up-and-down swivels: up and down only. Both: free. With two guns
  or more, a small `.` also shows where each gun's shots would actually land (for example on a wall in front of some
  of them). When not piloting, the marker is the spot you look at (Minecraft hides its crosshair in third person).
- **Pilot aiming**: while a walker is piloted, its gun swivels turn so the gun on each turret points as close to the
  marker's spot as it can. The gun is a Create Big Cannons cannon (breech to barrel) or a WariumCE gun (the way it
  faces); a turret with neither stays put.
- **WariumCE loaders**: battle cannon autoloaders, artillery autoloaders and artillery charge loaders on a walker
  are kept stocked from its ammo containers (`letitwalk_autopilot:warium/cannon_shells`, `/artillery_shells`,
  `/charges` item tags).
- **Auto fire (WariumCE)**: an Aggressive autopilot aims and fires the Warium guns on its walker and its turrets, with
  no wiring, picking the ones that are not overkill for the target. Players and mobs get the small guns (machine guns,
  minigun). A walker clearly smaller than this one (under 60% of its size) also gets the medium ones (autocannons,
  rocket pods). A walker about this size or bigger gets everything, battle cannons and artillery included. Sizes are
  the block tags `letitwalk_autopilot:warium/fire_small`, `fire_medium` and `fire_large`. A wild mech shoots the
  nearest player (or the walker they pilot); a player's mech shoots wild aggressive mechs first, then hostile mobs.
  Warium guns aim within about 40 degrees of where they face; gun swivels also turn their turrets to the target.
  Ranges: 64 blocks for small guns, 96 medium, 160 large. Works in any mode, including Off.
- **WariumCE**: Warium guns on a walker or ship, on its body or on its turrets, are reloaded from that structure's ammo containers as soon as they are empty (checked every second). A wait can be added per kind in `[weapons]` in the config: `lightReloadSeconds` (machine guns, autocannon drums, smoke launchers), `heavyReloadSeconds` (battle cannons, artillery, rocket pods), `missileReloadSeconds` (Spear rocket pods); all 0 by default. The guns covered are listed in the block tags `letitwalk_autopilot:warium/*`.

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
- Aggressive mechs without guns melee nearby players only. Auto fire checks no line of sight and does not lead moving
  targets or allow for drop. Create Big Cannons cannons are aimed by swivels but not fired yet.
