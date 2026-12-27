# Distant Ships

A NeoForge mod for Minecraft 1.21.1 that will show simplified versions of far away
[Sable](https://github.com/ryanhcode/sable) sub-levels, such as Create Aeronautics ships. It is meant
for servers where players can see far with an LOD mod like Voxy, but ships disappear long before the
terrain does.

**Status:** early development. The mod does not show distant ships yet, but `/distantships preview` shows the
simplified models of nearby ones.

## Goals

- Ships stay visible for thousands of blocks.
- Almost no extra work for the server, and little network traffic.
- Ships do not have to be loaded to be visible.

The planned approach is described in [docs/design.md](docs/design.md).

## Requirements

- Minecraft 1.21.1 with NeoForge 21.1.229 or newer
- Sable 2.0.3 or newer
- Installed on both the server and the client

## Development

You need Java 21. On Windows, use `gradlew.bat` instead of `./gradlew`.

| Command | What it does |
|---|---|
| `./gradlew build` | Builds the mod into `build/libs` |
| `./gradlew runClient` | Starts the game with the mod, Aeronautics and Sodium |
| `./gradlew runGameTestServer` | Starts a server, runs the game tests and exits |

Both `build` and `runGameTestServer` also run on GitHub for every push.

## License

[MIT](LICENSE). The project started from the NeoForge MDK template, see
[TEMPLATE_LICENSE.txt](TEMPLATE_LICENSE.txt).
