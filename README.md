# Let It Autopilot!

is an addon that brings a lot of features and bug fixes to Let It Walk! 0.1.5 with the industrial theme. It started with an autopilot, but it now also has everything you need for mecha fights (everything is configurable of course).

**This includes:**

- An Autopilot block that:
  - Links to the walker core and gives it pathfinding around obstacles
  - Has different behaviors such as following, wandering, passive, aggressive...
  - Can be given a Walker Plan to loop it on a route or send it to a point to attack (it circles around it)
  - Can be given a Player ID so it only follows that player
  - Aims and fires the WariumCE guns of the walker by itself when aggressive

Note: the walker will be forceloaded when given a target or when following you.

![The Autopilot block](https://cdn.modrinth.com/data/cached_images/c312b5db380043f0aa59f904f1e93e9ba9efc12c.png)

- Weapons for walkers and vehicles (made for WariumCE and Create Big Cannons, both optional):
  - Gun Swivels: turret bearings that turn everything built on them towards where you look. They can be set to Default, Anti-Air (shoots ahead of the target) or Artillery (where you are given a nice spatial GUI)
  - They also work without a walker, just bind them to a typewriter or a lectern with a linked controller
  - A weapon list to choose what you fire, sights that show where your shells will land, target lock-on and a zoom
  - Artillery sights with a compass, an elevation ruler and the predicted landing coordinates (uses Distant Horizons for far terrain ballistic shots if you have it)
  - Ammo Containers: they connect like vaults and reload the guns on your vehicle
  - The AIO Shell: a Create Big Cannons shell with its propellant built in. Cannons on a vehicle load themselves with it (no more loading by hand)
  - WariumCE missiles are guided by your lock and get a marker on your screen, and the ones locked on you are marked.

- Heavier and more realistic walkers:
  - Overhaul of LIW's feet blocks being used as ground contact points and allowing for palm and toes on legs with accurate ground contact.
  - Log blocks destruction (doesn't drop to prevent lag and abusing this feature)
  - Ground "destruction". Grass blocks are turned into coarse dirt and stone into cobble if your machine is heavy enough.
  - Steam boost: put a heated Create boiler against the back of the Walker Core to unlock a 6th gear. The heavier the walker, the bigger the boiler (and yes, the joints go "pshhh" because cool steam go brrr)

Note: walkers built before version 1.1.24 (or before this addon was installed) need to be disassembled and reassembled once to get the new feet.

- Naturally spawning enemies:
  - Walkers can be found in nature and the aggressive ones will try to attack you. Only one can spawn per region.
  - Defeating a walker will "free" its region, so no new ones will spawn there. It also raises an invisible progress level (shared by the whole server), and stronger walkers will start spawning.
  - Fleeing combat will result in the enemy walker giving up after some chasing and the progress going down, making the next enemies weaker.

Note: natural spawning is off by default, and you need to add your own walker schematics. You can do both in game from Mods > Let It Autopilot > Config: add your walkers there, then turn on Natural Spawning in the general settings (or read guide.md in the mod's config folder). Add at least one walker with size class 1, because bigger ones only unlock after defeating smaller ones.

- The Courier Ant:
  - A little guy that picks up loose Create packages and brings them to the frogport you named it after. It can climb walls and walk on ceilings too. (idrk why I added that but you have it ig)

- Various bug fixes and tweaks for LIW:
  - The pilot controls don't cancel left and right clicks anymore when unbound, allowing for other interactions with surrounding elements (levers, buttons... ect) with mods such as Dashpanels.
  - Swimming with a mech is now easier, mainly getting out of the water, and you can also walk underwater (note that when given a target, the autopilot can use jet boots over oceans to get to its goal or swim if it really needs to)
  - Super glue and honey glue stay on walkers when assembling them
  - Walker body and leg part size limits can be changed in the config
  - Parked legs hold still and hanging legs swing under their own weight

- Compatibility:
  - "Create: Radars": guided WariumCE missiles set off the alarm, and radar-guided ones can be jammed with the directional jammer
  - Open Parties and Claims: strangers can't command your walkers, and walkers don't break logs or leave footprints in protected claims

**Requires:** Minecraft 1.21.1 (NeoForge 21.1.x), Create 6.0.10, Sable 2.x and Let It Walk! 0.1.5.

**Optional:** WariumCE, Create: Radars, Create Big Cannons, Open Parties and Claims (OPAC).

---

# More details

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
- **World progress**: The addon works with a progress system shared by the whole server. In a new world, only small walkers (class 1) will spawn. Every 2 wild walkers defeated unlocks the next class (up to 7, class 8 needs 20 defeats). If you flee a fight, the progress goes down by one. When defeating a mecha, the region it spawned in will be set as "free" which will prevent any future spawn (prevents spawns in bases).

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

- `spawn.enabled`: turn natural spawning on or off. Off by default.
- `spawn.oneInChunkLoads`: roughly 1 in N chunk loads rolls a spawn. Default 600.
- `spawn.maxBlockLight`: spawn only where block light is at or below this. Default 7.
- `spawn.defeatsPerClass`: wild mechs to defeat to unlock the next size class. Default 2.
- `spawn.class8Defeats`: wild mechs to defeat before size class 8 can spawn. Default 20.
- `spawn.playerRadius`: mechs only spawn within this many blocks of a player.
- `control.turnSign`: set to -1.0 if mechs turn the wrong way.

## Textures and models

All textures and models were made by me, Artmoby.
