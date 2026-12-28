# Test world

An ocean with about 500 ships, to look at the models in different situations: a crowded spawn, communities of different
sizes, ships far away from everyone, and six that fly in circles. There is no gravity, so ships stay where they are.

These commands bring you to a good place to look. They need cheats.

| Command | Place |
|---|---|
| `/function testworld:spawn` | In the middle of the crowded spawn |
| `/function testworld:spawn_far` | Spawn from 900 blocks away |
| `/function testworld:spawn_night` | Spawn at night, from 500 blocks away |
| `/function testworld:community` | A community |
| `/function testworld:community_far` | The same community from 600 blocks away |
| `/function testworld:remote` | Far away from everyone, where all ships in view are models |
| `/function testworld:moving` | Ships that fly in circles, also when nobody is near |
| `/function testworld:overview` | High above the world |

`/distantships status` shows how many ships the server knows, how many are loaded, and how much time the mod takes.

## Load test

`/loadtest start <players> <ships> <moving> [seconds]` adds simulated players who fly around, unloaded ships until there
are as many as you asked for, and lets some of the loaded ones move. For example, `/loadtest start 20 3000 60 60`.

- The bar at the top shows the time that each tick takes, for the whole server and for the mod.
- Simulated players glow, and `/spectate loadtest_8` flies along with one of them.
- It first waits until everyone has received their models. Then it measures for the number of seconds, or until
  `/loadtest stop`.
- The results are shown in the chat and in the log, so it also works from the console of a server.

A tick may take 50 ms. With many players, the whole server can take longer than that while they join, because it has to
load the world around all of them. The players and extra ships are removed at the end, but ships that moved stay where
they are. Only use this in a test world, also because a crash can leave the extra ships behind.

Closing a world while Minecraft is still making many chunks can hang forever at "Saving world". That also happens with
everything of this mod turned off. The development version therefore finishes them first, which can take up to a minute.
The released mod does not do this.

## Making it again

1. Copy `server.properties` to `run/server`, and `datapacks` to `run/server/world`. The world must not exist yet.
2. Optional: save a large ship with a structure block, and put the file in
   `run/server/world/generated/distantships/structures/large_ship.nbt`. Without it, all ships are simple ones.
3. Start the server from the IDE or with `./gradlew runServer`, and run `testworld` in its console.
4. Wait for "The test world is finished" and half a minute more, then run `stop`.
5. Copy `run/server/world` to the `saves` folder of the game. Turn on cheats with "Open to LAN", or set `allowCommands`
   to 1 in `level.dat`.
