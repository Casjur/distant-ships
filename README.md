# Distant Ships

A NeoForge mod for Minecraft 1.21.1 that shows simplified versions of far away
[Sable](https://github.com/ryanhcode/sable) sub-levels, such as Create Aeronautics ships. It is meant
for servers where players can see far with an LOD mod like Voxy or Distant Horizons, but ships
disappear long before the terrain does.

**Status:** early development. Distant ships are visible, including large propellers and other moving parts.
They work with shaders, Voxy and Distant Horizons, but have not been tested on a real server yet.

## Goals

- Ships stay visible for thousands of blocks.
- Almost no extra work for the server, and little network traffic.
- Ships do not have to be loaded to be visible.

The approach is described in [docs/design.md](docs/design.md).

## Requirements

- Minecraft 1.21.1 with NeoForge 21.1.229 or newer
- Sable 2.0.3 or newer
- Installed on both the server and the client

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
