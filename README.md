# Distant Ships

A NeoForge mod for Minecraft 1.21.1 that shows simplified versions of far away
[Sable](https://github.com/ryanhcode/sable) sub-levels, such as Create Aeronautics ships. It is meant
for servers where players can see far with an LOD mod like Voxy or Distant Horizons, but ships
disappear long before the terrain does.

**Status:** beta. Distant ships are visible, including large propellers and other moving parts, and work with shaders,
Voxy and Distant Horizons. Read [Before you install it](#before-you-install-it) first.

## Before you install it

- **Practically all code was written by AI** (Claude), and so were the automatic tests and most of this text. The idea,
  the direction and the testing in the game came from Casjur, who is not an experienced modder and cannot judge the code
  in detail. No experienced modder has reviewed it.
- **It has not been used on a real server with many players.** It was tested in small worlds, with simulated players
  and with automatic tests. Try it on a copy of your world first, and make backups.
- **Updates and support are not promised.** This is a hobby project. Problems can be reported as
  [issues](https://github.com/Casjur/distant-ships/issues), but it can take months before someone looks at them.
- **An update of Sable can break it**, because it uses parts of Sable that are not meant for other mods. Test every
  update of Sable before using it on a server.

Anyone may change this mod, continue it or use parts of it, see [License](#license).

## Goals

- Ships stay visible for thousands of blocks.
- Almost no extra work for the server, and little network traffic.
- Ships do not have to be loaded to be visible.

The approach is described in [docs/design.md](docs/design.md).

## Requirements

- Minecraft 1.21.1 with NeoForge 21.1.229 or newer
- Sable 2.0.3 or newer
- Installed on both the server and the client. Players without it can still join, but do not see distant ships. Players
  with another version of the mod can be refused.

It was tested with Sable 2.0.3, Create Aeronautics 1.3.0, Create 6.0.10 and Sodium 0.8.12.

## Known limits

- After a ship is changed, it takes about a minute before that is visible from far away, and up to 5 minutes from more
  than 1000 blocks away.
- Signs, springs, ropes and the blades of small propellers are not shown, and some
  [other blocks look different](docs/design.md#blocks-that-look-wrong).
- Players can see ships from thousands of blocks away, also ones that others would like to keep hidden. The distance is
  a setting of the server.

## Removing it

Make a backup, stop the server and take the mod out of the `mods` folder. The mod adds no blocks or items and does not
change ships, so ships stay as they are and only stop being visible from far away. This was tested on a server with 506
ships, of which the 56 loaded ones were compared block by block.

These files stay behind, and can be deleted:

- `data/distantships` in the folder of the world, and in its `DIM1`, `DIM-1` and other dimension folders
- `config/distantships-server.toml` on the server
- `config/distantships-client.toml` and the folder `distantships` in the game folder of players

If you put the mod back later, delete the `data/distantships` folders first. It then reads all ships again,
and large propellers appear once their ship has been loaded. If you keep the folders, ships that were built, changed or
deleted in the meantime can be missing or wrong for a while.

## Settings

- **Players:** in the game, open *Mods*, choose *Distant Ships* and click *Config*.
- **Servers:** `config/distantships-server.toml`. The comments in the file explain each setting.

Operators can use these commands:

- `/distantships status` shows how much time the mod takes on the server.
- `/distantships reload` compares all distant models with the files of Sable, and corrects what is wrong. Use it after
  putting back a backup, or if models are missing or wrong. The server can freeze for a moment, because it saves first.

## Development

You need Java 21. On Windows, use `gradlew.bat` instead of `./gradlew`.

| Command | What it does |
|---|---|
| `./gradlew build` | Builds the mod into `build/libs` |
| `./gradlew runClient` | Starts the game with the mod, Aeronautics and Sodium |
| `./gradlew runServer` | Starts a dedicated server in `run/server`, to join at `localhost` |
| `./gradlew runGameTestServer` | Starts a server, runs the game tests and exits |

Both `build` and `runGameTestServer` also run on GitHub for every push.

## License

[MIT](LICENSE). The project started from the NeoForge MDK template, see
[TEMPLATE_LICENSE.txt](TEMPLATE_LICENSE.txt).
