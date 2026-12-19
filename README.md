# Let it Walk! Autopilot

This is an addon for **Let it Walk!** 0.1.5 (NeoForge 1.21.1) that adds features and fixes bugs. Its main feature is an autopilot
block that links to a Walker Core and steers the walker by feeding it the same inputs the pilot controls use, but I also cramped a bunch of compatibilities for Warium and CBC to create the ultimate mecha fighting gameplay. (Everything is of course configurable)

## Fixes and tweaks to Let it Walk

- **Walker size limits are configurable** (`[walker]` in `letitwalk_autopilot-common.toml`): Max body blocks (default
  8192) and blocks per leg segment (default 1024).
- **Clicks work while piloting** LMB and RMB are now unlocked when no frequency is set, allowing interactions with other elements such as dashpanels while piloting.
- **Glue stays on walkers**: Super glue and honey glue now stay when assembling a walker. 
- **Honey-glued legs**: Let it Walk normally auto detects legs from gaps between the joints you put, which means you always need to clearly separate the joints. This addon makes it so you can now honey glue leg parts to precise which is which.
- **Copycats+ schematic crash**: Placing a schematic preview with copycats+ blocks would sometimes just crash the game. So now it's fixed. 
- **Particle Lag fix**: large particles (such as the ones from WariumCE's smokes) would create monstrous lag. They now phase through sable bodies to not destroy gameplay.
- **Swimming**: LIW 0.1.5's swimming mechanic was unfinished. The legs were swimming backwards and getting out of water was an actual challenge. This is now fixed and you can also walk underwater by holding X (by default). You can also go back to swimming by jumping to the surface of the water.
- **Water stays on walkers**: water placed on a walker no longer vanishes when the walker rescans its blocks.
- **Gentler self-righting**: the body turns back level more softly (`[walker] rightingStrength`, 2.5; Let it Walk
  uses 4.0).
- **Hanging legs swing**: a leg that isn't touching the ground swings under its own weight as the body moves
  (`[walker] hangingLimbSwing`).
- **Parked legs hold still**: once a parked walker has lowered its body and every leg is planted, the legs stop
  moving until it is unparked (`[walker] freezeParkedLegs`).

## Features

- **Autopilot block**: a single 1x1x1 block, craftable. It links to a Walker Core on the same body.
	- **HUD** opened by right-clicking the block. In it you can configure the autopilot mode and other settings.
	- **Player ID**: shift + right-click to bind it to yourself, then right-click an autopilot with it. In
  Follow mode that autopilot follows only that player. Shift + right-click the autopilot with an empty hand to take
  the ID back out.
	- **Stands aside for a pilot**: while a player is on the walker's controls (pilot controls or a remote), the autopilot
  does nothing and leaves the walker to them, whatever its mode. Its guns stop too, unless the Gun Override tab is On
  (Off by default).
 A following mech will stops when the player is on it (Otherwise it would spin in circles to try facing the player)
- **Redstone output**: The autopilot will output a signal of 0 to 15 based on the angle to the target, just like the navigation table from aeronautics.
- **Natural mech spawning**: You can toggle natural spawing. On chunk load a rare roll will spawn a walker. Create schematic works: if you build a mech, you can save it unassembled with the Schematic and Quill, and put the `.nbt` file in
  `config/letitwalk_autopilot/schematics/` named `<behavior>_<feet>_<body>_<class>.nbt` (see `config/letitwalk_autopilot/guide.md`). It needs a Walker Core and an autopilot. If all that is met it will be able to spawn.
- **World progress**: The addon works with a progress system. Upon creating a world, your reputation will be set to 1. Only small wakers (class 1) will spawn. If you defeat a class 1, your reputation will go up to 2. This will make class 2 walkers able to spawn. If you flee a fight, it will go back to 1. When defeating a mecha, the region it spawned in will be set as "free" which will prevent any future spawn. Reputation is per player but freed land is shared through a whole server (allows for choice of gameplay and prevents spawns in bases).

## Courier Ant

This little guy tidies up loose Create packages. You can place one on the ground and give it an address by shift clicking it. Once you do that, it will seek out packages in a 32 blocks radius and deposit them into a frogport of the same name in a radius of 64 blocks. It's able to climb walls and walk on ceilings too. Ranges and walking speed are in the
`[courier_ant]` config section.

(Also works with Sable)

## Weapons (in progress)

- **Gun Swivel**: a one-axis turret bearing. On a walker or ship it splits; the top and everything built on it turns on a motor.
- **Ammo Container**: merges like a vault (1x1 up to 3 long, 2x2 up to 5 long). Holds walker rounds and WariumCE ammo.
- **Aim marker**: while you pilot a walker (first or third person), `> ° <` is the goal for your guns: where you
  look, but moving only the ways the walker's gun swivels allow between them, relative to its body. No swivels:
  straight ahead. Only side-to-side swivels: side to side only. Only up-and-down swivels: up and down only. Both:
  free. Each gun also gets a small `.` where its shell would land, following the shell's drop (each WariumCE gun's
  muzzle speed, per barrel, doubled with Ritchie's Projectile Library as Warium does, and arrow physics); Create Big
  Cannons cannons, whose speed depends on their charges, use a straight line. Smoke launchers get no dot. Sights see
  through the walker's own body and turrets. When not piloting, the marker shows in third person only, at the spot you
  look at (Minecraft hides its crosshair there).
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
- **Cannon recoil (WariumCE)**: Warium already kicks the structure a gun is built on when it fires. Battle cannons and
  artillery kick at 400 by default (Warium's own: 200 and 320), set by `cannonRecoil` in `[weapons]` (0 keeps
  Warium's). Warium's speed scaling and its `wariumBlockWeaponRecoil` gamerule still apply.
- **WariumCE**: Warium guns on a walker or ship, on its body or on its turrets, are reloaded from that structure's ammo containers as soon as they are empty (checked every second). A wait can be added per kind in `[weapons]` in the config: `lightReloadSeconds` (machine guns, autocannon drums, smoke launchers), `heavyReloadSeconds` (battle cannons, artillery, rocket pods), `missileReloadSeconds` (Spear rocket pods); all 0 by default. The guns covered are listed in the block tags `letitwalk_autopilot:warium/*`.

## Requirements

- Minecraft 1.21.1, NeoForge 21.1.x
- Create 6.0.10, Sable 2.x, Let it Walk! 0.1.5
Optional:
- WariumCE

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

All textures and models were made by me, Artmoby.
