# Design

This describes the plan. Update it when a decision changes.

## Terms

- **Sub-level**: Sable's name for a group of blocks that moves freely, such as an airship, a car or one segment
  of a dragon. The code uses this name. "Ship" is only used in the name of the mod.
- **Contraption**: Create's name for blocks moved by a bearing, piston and so on, such as a propeller. A
  contraption can be part of a sub-level.
- **Model**: the simplified version of either one.

## The problem

Sable only keeps a sub-level loaded while the chunk it is in is loaded on the server, and only sends those
within its tracking range (320 blocks by default). A sub-level that is sent arrives with all its chunks,
and its movement is updated every tick. Raising that range makes every distant sub-level as expensive as a
nearby one.

## The approach

Sable keeps handling nearby sub-levels. Beyond its range, this mod shows a simplified model instead.

**Server**

- Keeps a list of sub-levels: position, rotation and a simplified model. The list is separate from Sable's
  loaded ones, so an unloaded sub-level stays visible at its last known position.
- Builds a model once, and again only after the blocks change. Blocks are read on the server
  thread; the model is built on a thread of its own with a low priority, so making chunks does not have to wait for it.
- Sends a model only to players who do not have it yet, and spreads large amounts over time. Movement is sent less often for
  sub-levels that are further away, and not at all for those that do not move.

**Client**

- Saves models on disk, so rejoining does not download them again.
- Draws each moving model as one mesh and smooths its movement between updates. Combines models that stand still.
- Hides the model while Sable shows the real sub-level.

## Where the code is

| Package | Contents |
| --- | --- |
| `model` | Turning blocks into a model, and a model into bytes. Used by both sides. |
| `network` | The messages between the server and the client. |
| `server` | The settings, the commands, and measuring the time that the server spends. |
| `server.record` | Which sub-levels exist, their models, and saving them. |
| `server.send` | Who gets which sub-levels, and when. |
| `client` | The distant sub-levels that a client knows, how they move, and saving their models. |
| `client.mesh` | Turning a model into shapes and colours. |
| `client.render` | Drawing: meshes, depth, fog, shader packs, and the terrain of Voxy and Distant Horizons. |

Tests are in the same packages in `src/gametest`, which is not part of the released file.

## The model

A model is a grid of cells. A cell is one block wide, or larger if the bounding box of the sub-level is more than
2,000,000 blocks. Each cell holds its most common block. Cells that cannot be seen from outside, also not through blocks
like fences and glass, are marked as hidden.
That makes models smaller, and players with a modified client cannot see what is inside.

The server only makes the most detailed version. The client makes the others itself:

- **Nearby**, where a block is at least 3 pixels wide: the real shapes and textures of the blocks. This mesh is only made
  when it is needed, because it is large. What a block entity draws itself, such as a water wheel, is missing.
- **Further away**: single-coloured cells, with the average colour of the block's texture on that side. Each level has
  cells twice as wide, and the simplest one whose cells are at least a pixel wide on the screen is drawn.

The client also works out the light of lamps and the sky from the blocks of the model, so windows glow at night.

Measured on an airship of 95 x 64 x 45 blocks:

| | |
|---|---|
| Copying the blocks, on the server thread | 0.3 ms |
| Checking whether they changed, on another thread | 3 ms |
| Building the model, on another thread | 15 to 20 ms |
| Model after compression | 12 KB |
| Making all levels with single colours, on another thread of the client | 34 ms |
| Rectangles to draw for those, from the most to the least detailed level | 13,900, 3,500, 900, 200 and 50 |
| Making the mesh with textures, on another thread of the client | 47 ms |
| Rectangles to draw with textures | 58,000 (8 MB) |

`/distantships preview` shows the models above the real sub-levels, to compare them.

## The server's list

`SubLevelStore` holds the last known position, group and compressed model of every sub-level, and is saved with the
world. `SubLevelRecorder` keeps it up to date:

- Sable tells when a sub-level is loaded, unloaded or deleted. Only a deleted one is forgotten.
- Sable does not tell when blocks change, but NeoForge has an event for blocks that notify their neighbors, which
  practically every change does. A sub-level is checked one minute after its first change, so building does not cause a
  new model for every block. For other blocks in the world, the event costs about 20 ns.
- A sub-level that loads is checked after a minute as well, because its moving parts appear later than its blocks. That
  does not copy the blocks if they are the same as in the last model. A new one is also checked right away.
- When a new one appears that touches others, all of them are checked together after a second. Otherwise, a part that
  broke off is shown twice for a while. The same happens when one is deleted next to others that changed, because it can
  be a part of them now. Sable does not tell which ones belong together, so this looks at their positions. While
  something is falling apart, this is done at most once per 5 seconds.
- Sub-levels smaller than `min_size` are ignored, such as debris. Their own longest side counts, however they are turned,
  or the size of everything they are connected to. That is also checked when they unload, because debris can lose blocks.
- All loaded sub-levels are also checked every 10 minutes, for the few changes without an event.
- At most one sub-level is checked per tick, and none while 20 models still have to be made, so a machine that keeps
  making or changing sub-levels cannot fill up the memory. A model is only built again if the blocks changed, and only
  sent again if the change is visible from outside.
- An unloading sub-level is checked right away if its blocks changed, because they are gone afterwards. A change without
  an event can be missed then, until the sub-level has been loaded for 10 minutes.
- Connected sub-levels get the same group.

The list is saved in `data/distantships` in the world folder, together with the rest of the world:

- There is a file for each area of 512 x 512 blocks, and only files with changes are written.
- The server thread only makes a copy. Another thread compresses and writes it.
- A sub-level stays in the file of the area where it was first seen. Moving it to another file could lose it in a crash.
- A new file is written next to the old one and then replaces it, so there is always a complete one.
- All files are read when the server starts. One that cannot be read is renamed, and its sub-levels are unknown until
  they load.

`/distantships status` shows operators what the server remembers, and how much time the mod takes.

### Sub-levels that do not exist any more

Someone can delete the files of Sable, put back a backup, or delete a sub-level while this mod is not installed. Then
nothing tells the mod, so `MissingSubLevels` looks for them. A sub-level is forgotten if all chunks around it are loaded,
but Sable does not have it and is not waiting to load it, in two rounds of at least a minute. It checks one sub-level per
tick. Until someone comes near, it stays visible.

### Reading everything again

`/distantships reload` repairs the list while people are playing:

- Sable saves first, so its files are complete. That happens on the server thread, just like when the world is saved.
- Loaded sub-levels get a new model from their blocks.
- The others are read from the files of Sable, like [the first time](#sub-levels-that-existed-before-the-mod). A model
  that is still right is kept, because it can have moving parts that are not in the files.
- What is not in the files is forgotten, unless something in them could not be read.
- Everything is sent to all players again. They still have most models on their disk.

### Sub-levels that existed before the mod

The first time that a level starts with the mod, `ExistingSubLevels` finds all of its sub-levels in the files of Sable
(`sublevels` in the world folder). The setting `read_existing_sub_levels` turns this off, and then they are unknown until
they load once.

- The files are read into memory while the server starts. Sable cannot write to them yet, and nobody is playing. They are
  never changed.
- The models are made later, on the thread for models. One chunk with sub-levels at a time, so new models of loaded
  sub-levels do not have to wait for all of them.
- Only sub-levels that Sable's files list for a chunk count. The others are leftovers that would never load.
- A sub-level that loads before its turn is skipped, because its file can be outdated.
- Sable also saves sub-levels together that only touch. Those are in the same group until they load.
- Propellers and other moving parts are not in the blocks that Sable saves, so they are missing until the sub-level loads.
- When it is finished, the empty file `existing_read` is written to `data/distantships`. If the server stops earlier,
  it starts again the next time. Deleting `data/distantships` while the server is stopped makes it start over.

This depends on the format of Sable's files, which is not an API. If it changes, there are errors in the log, and those
sub-levels are unknown until they load.

Tested with 506 sub-levels: reading took 35 ms, and all models were there four seconds later. All blocks and models were
the same as after loading them.

## Networking

The server tells clients about new or changed sub-levels, new positions, changes in how parts move, and sub-levels to
forget. The channel is optional, so players without the mod can still join. That was tested with a real client, and so
was joining a server without the mod.

Models are sent separately, because most players already have them. The server only sends the hash of a model, which is
half of its SHA-256. The client looks for it on its disk, and asks the server for the models that are not there. The server
only sends a model that it told that player about, and only once each time, so nobody can make it send more than that.

- Twice per second (a setting) there is a round, in which all players of a level get an update. The server thread only collects what
  changed and where the players are. Another thread has its own copy of the list, finds out what each player needs and
  sends it. A round only starts when the last one is finished, so if the server is too busy, there are fewer updates and
  no work piles up.
- Most sub-levels are not loaded, so they cannot move or change. For those that can, there is a list for each player
  with the ones that the player has a model of. An update only looks at that list, which is made again every 5 seconds,
  and at new models.
  Sub-levels stay in it for 6 minutes after they are unloaded, so everyone gets their last model and position.
- When the player has moved 100 blocks, other sub-levels may have come into view. Only then, a full scan looks for them.
- A full scan uses a grid with cells of 512 x 512 blocks. Each cell only has sub-levels of about the same size, so it can
  be skipped if they are all too small to see from there. A grid by position alone would not help much, because players
  can see about as far as the map is large.
- New sub-levels and models are sent nearest first, up to a number of kilobytes per second together. Hashes get at most
  half of that, so models nearby do not have to wait for everything far away. Changed models are sent again, but beyond
  1000 blocks at most every 5 minutes.
- Small sub-levels are only sent to players who are close enough: up to 400 blocks away for each block of size, where
  they are about two pixels wide. For connected sub-levels, the size of the whole group counts.
- A position takes about 20 bytes. Sub-levels beyond 1000 and 2000 blocks get a half and a quarter of the updates, and
  movement of less than about a pixel is not sent.

See [Large numbers](#large-numbers) for how long an update takes.

Models on the client are in `distantships/models` in the folder of the game, in a file for each hash:

- A changed model has another hash, so an old one can never be used by mistake. Sub-levels that look the same share a
  file, also on different servers.
- When the folder is larger than 100 MB (a setting) while joining a server, the models that were not used for the longest time are
  removed.
- The host of a world does not use it, because then nothing goes over the internet.
- Another thread uses the files. Reading 10,000 small models takes 3.6 seconds, and writing them 15 seconds.

Measured on a local server with the test world, with 483 sub-levels in view and 64 KB per second:

| | Downloaded models | Time until all are there |
|---|---|---|
| Joining for the first time | 389 KB | 7.1 s |
| Joining again, after restarting the game and the server | 0 KB | 1.1 s |
| Coming back after flying far away | 0 KB | 1.0 s |

An update of the mod can change how models are stored. Each model is then downloaded once more, after its sub-level was
loaded on the server.

Considered, but not worth it for now:

- **A quadtree** instead of the grid. With a crowded spawn and 12 communities, finding what is near takes about a quarter
  of a full scan. The grid only spends a tenth of that on going through its cells, and most sub-levels it finds are
  really in range. So even a perfect search would make a full scan only about 10% faster.
- **Sending only the changed blocks.** It saves a few kilobytes per minute, but the client would have to keep all
  blocks in memory, still has to make the whole mesh, and could end up with a wrong model after a missed change.

The distance and the speed are [settings](#settings).

Known limits: a deleted sub-level can be visible as a model for up to half a second.

## Drawing

Models are drawn the way Minecraft draws entities. Iris replaces that part of Minecraft, so shader packs light the models
and add their own haze. The mod only asks Iris whether a shader pack is used. Tested with Photon, Complementary Unbound
and Mellow, by day and by night, with and without Voxy.

Minecraft's own fog is turned off for models, because it hides everything beyond the render distance. Where models are
drawn depends on what else there is:

- Normally, models are drawn where they really are. Minecraft cuts off everything beyond its far plane, so models use a
  projection that reaches further. Its depth is made to match that of Minecraft around the render distance, so models and
  other things cover each other correctly.
- Shader packs hide everything beyond the render distance as well, using the depth. So with a shader pack, the depth of
  models is squeezed, as if everything were closer than 60% of the render distance, but still in the right order.
- Voxy moves the far plane and the fog away, but still not far enough for all models. The same is done with Voxy, only with
  a much larger distance.
- Distant Horizons draws its own terrain over everything near the render distance and beyond, using the depth. So the same
  is done as with a shader pack. Without that, most models disappear.

Squeezed depths cannot be compared with those of the world. `WorldDepth` therefore squeezes the depth of the world in the
same way just before models are drawn. It also adds the depth of the terrain of Voxy or Distant Horizons, which they keep in
a texture of their own. Afterwards, everything except the models gets its own depth back, because shader packs need it. That
takes four passes over the depth of the screen, and 0.5 ms per frame at 1920 x 1080 with Photon.

Distant Horizons has an API for its depth. With a shader pack, Iris draws that terrain with another projection, which is
asked from Iris: with the one from the API, a wall at 310 blocks seemed to be at 109. Voxy does not, so its texture and projection are read with reflection. If either
fails, only their terrain does not hide models.

A model stays visible until Sable has prepared all blocks of the real sub-level for drawing, which takes from a few
milliseconds up to seconds. It is at the position of the real one during that time.

Without Voxy, Minecraft's fog hides real sub-levels near the render distance. Models have no fog, so a sub-level would
seem to fade away when coming closer. There, the model is drawn just in front of the real one instead. Shader packs have
such fog too, and it starts closer by.

SSRD extends the range of full sub-levels, but only shows those that the server has loaded. Tested with version 1.8.3 and
Voxy: models fill in the others, and hide where SSRD shows the real one.

Known limits: with Distant Horizons 3.5.0 and Iris together, the terrain of Minecraft itself sometimes disappeared after
teleporting. That also happened while this mod drew nothing. Drawing needs shader packs to use the projection that the game gives them for entities. The three tested ones do.
AeroSMP has its own version of Voxy, with the same fields, but its terrain can only be seen on their server.

## Large numbers

AeroSMP may have thousands of sub-levels. Those smaller than 4 blocks, such as debris, are ignored, unless they are
connected to something larger. Measured with 40% of them at spawn, 45% in 12 communities and 15% anywhere on a map of
10,000 x 10,000 blocks. Spawn and four communities are loaded, which is more than half of all sub-levels:

| Known sub-levels | 2,000 | 10,000 |
|---|---|---|
| Update for a player at spawn, twice per second | 0.02 ms | 0.13 ms |
| Update for a player in a quiet corner | 0.01 ms | 0.05 ms |
| Full scan at spawn, after moving 100 blocks | 0.2 ms | 1.1 ms |
| Saving, on the server thread | 0.3 ms | 0.4 ms |
| Saving, on another thread | 0.2 s | 0.3 s |
| Reading everything when the server starts | 0.06 s | 0.06 s |

Saving and reading were measured separately, with random positions and 8% of the sub-levels loaded.

Each known sub-level takes about 1 KB of memory. So 10,000 is no problem. With 100,000, a full scan takes about 19 ms,
which is too much with many players who fly around. Most of that goes to checking the models that the player already
has, so sending fewer models would help more than finding them faster.

Everything that the mod does on the server thread is measured all the time, and `/distantships status` shows it. This is
what the load test gives on a Ryzen 5 3600 with 35 simulated players, 3,000 known sub-levels of which about 300 are
loaded, and 60 that move:

| Average for each tick | Sending on the server thread | Now | Now, on other threads | Everything together |
|---|---|---|---|---|
| While everyone joins | 0.91 ms | 0.08 ms | 0.6 ms | 65 ms |
| Playing | 0.41 ms | 0.08 to 0.10 ms | 0.2 ms | 31 to 37 ms |

What is left on the server thread does not depend much on the number of players. A sub-level that is loaded again is not
copied to look for changes, unless blocks changed since the last time. The view distance was 6 chunks, because this
computer cannot load more for 35 players. Making models happens on other threads as well, and is not in the table.

`testworld/README.md` describes a world with a crowded spawn, communities and moving ships, to see all of this in the
game.

On the client, drawing each model separately is slow. Models that stand still are therefore combined for
each region of 512 x 512 blocks:

- A model that has never moved is combined right away. One that has moved has to stand still for a minute first.
- When a model starts to move, is removed, gets close enough for textures or is shown by Sable, its part of the mesh is
  skipped in the same frame. The mesh is made again in the background, at most once per second for each region.
- Models with more than 2,000 rectangles are drawn separately, because there is little to win.
- A region has several meshes of at most 10,000 rectangles, and at most one goes to the graphics card in each frame. A
  crowded region is 15 MB, and sending that at once caused hitches of 10 to 57 ms.

| 3,000 small models in view | Separate | Combined |
|---|---|---|
| No shaders | 53 frames per second | 593 |
| Complementary Unbound | 17 frames per second | 306 |

Everything that moves and has at most 64 rectangles, such as small propellers and segments of dragons, goes into one mesh
that is made again in every frame. Extra time per frame for 1,000 of them in view:

| | Separate | Together |
|---|---|---|
| Turning propellers of 3 x 3 | 5.7 ms | 1.6 ms |
| The same with Complementary Unbound | 19 ms | 3 ms |
| Small moving models | 5.5 ms | 0.4 ms |
| The same with Complementary Unbound | 19 ms | 0.4 ms |

Models with textures and larger ones that move are still drawn separately.

## Edge cases

What happens when something unusual happens to a sub-level, a player or the server:

| Situation | What happens |
|---|---|
| It splits, or something is taken off | All parts get their new model at about the same time, after one to five seconds. Beyond 1000 blocks, the old part can take up to 5 minutes |
| It is added to another one | Its model disappears at once, and the other one is replaced after one to five seconds |
| It becomes normal blocks again | Sable deletes it, so its model disappears |
| It is connected with a rope or spring | Both keep their own model, and they get the same group when they are checked |
| It explodes, or a machine changes it | The same as when a player changes it |
| A machine changes many blocks all the time | One check per minute. 1000 changes per tick cost 0.2 to 0.3 ms, while Minecraft and Sable need 250 to 360 ms for them |
| Nobody steers it | It makes no difference. If it is loaded, it moves, and otherwise Sable stops it too |
| Someone shoots at a model | Nothing, because it is only a picture. If the projectile loads the chunks there, it can hit the real one |
| It is teleported | Models that move more than 500 blocks at once do not fly there. The last position is also right if it unloads at once |
| Its blocks change just before the server stops | The new model is made before the server stops, for at most 2 seconds. What is not finished is made when it loads again |
| The same, but the server crashes | The saved model is marked as outdated, and replaced when it loads again |
| It is deleted without Sable telling so | See [below](#sub-levels-that-do-not-exist-any-more) |
| The files of the mod are damaged | What can be read is kept. The rest is read from the files of Sable |
| The files cannot be written, for example with a full disk | They are written again with the next save |
| A player goes to another level | The first message there makes the client forget everything, because messages about the old level can arrive late. This also covers going back at once |
| Something goes wrong for one player | The others still get their updates, and that player starts over |
| A player changes resource packs | The meshes are made again |
| The mod is only on one side | Players can join, and see no models |
| Both sides have different versions of the messages | NeoForge refuses the player, and tells which mod is the cause |
| Blocks are changed without notifying neighbors, for example by an editor | Noticed within ten minutes, as long as it is loaded |
| Someone puts back old files of Sable only | `/distantships reload` corrects the list |

## Settings

Players find theirs in the list of mods, so there is nothing new in the menu with options. They are saved in
`config/distantships-client.toml`. Server owners use `config/distantships-server.toml`. The comments in those files explain
each setting.

- Most changes work right away. `ticks_between_updates` and `read_existing_sub_levels` need a restart, and `min_size` and
  `moving_parts` only affect a sub-level when it is checked or loaded again.
- Positions are sent at most twice per second, because clients do not get smoother with more. With fewer updates, far away
  sub-levels do not get even fewer, because clients see more than two seconds without updates as standing still.
- Clients only hide what they do not want to see. The server does not know their settings, so that saves no traffic. Only
  if everything is hidden, clients do not ask for models.
- Values that only make sense together, such as those for large meshes, are not settings.

## Moving parts

Builds can have hundreds of moving parts, such as a dragon with many segments. There are two kinds.

**Connected sub-levels**, for example joined by swivel bearings, ropes or springs. Each one has its own model and
position. Sable can list everything a sub-level is connected to, and those get the same group. Clients know the group:

- Sable decides for each sub-level whether a player is close enough. At the edge of its range, one half of a dragon can be
  real while the other half is a model. Models are always a bit late, so the client measures how far the real half is
  ahead, and moves the models of the other half by the same distance.
- When Sable stops showing a sub-level, its model starts at that same distance, and goes back to the position from the
  server within a second. This is also done for sub-levels that are not connected.

Measured with a dragon of 7 sub-levels that flies at 10 blocks per second:

| | Before | After |
|---|---|---|
| Gap between a real and a model segment | 4.2 blocks | 0.1 blocks |
| Jump when Sable stops showing a segment | 3.6 blocks | 0.3 blocks |

Sending a whole group in one message, with positions relative to a main part, was planned but is not needed. Positions of
one player's update already arrive in the same message, and small segments are cheap to send and draw.

Known limits: springs and ropes between sub-levels are not shown. Sable also hides springs from a short distance. The
rotation of a model is still late when it replaces a real sub-level that turns. While a group is around 1000 or 2000
blocks away, its nearest half can get more position updates than the rest.

**Contraptions**, such as propellers. Sable gives access to their blocks and their position within the sub-level, without
needing Create. Each becomes a part with its own mesh, stored together with the model of the sub-level:

- The server compares the rotation in the last two ticks to know the speed, twice per second. It only sends a message
  when the speed or position changes. Clients keep parts turning by themselves.
- Those changes are sent up to 200 blocks away for each block of the part's size, where it is about 4 pixels wide. That is
  about 900 blocks for a propeller of 3 x 3, and as far as the ship itself is visible for something enormous.
- An unloaded sub-level keeps the last speed, so its propellers do not freeze.
- Parts that look smaller than 4 pixels are not drawn. The largest 32 parts of up to 50,000 blocks are included, because
  their blocks are read on the server thread.

Measured on an airship with two propellers of 69 blocks: they add 140 bytes to the model, reading their blocks takes
1 ms or less, and measuring their speed 0.0025 ms.

Known limits: contraptions that are not on a sub-level, such as windmills on the ground, are not shown. Small propellers
that are a single block are missing, because a block entity draws them. A part that starts or stops being a contraption
shows up after a minute, like other changes to blocks.

## Blocks that look wrong

All 2,246 blocks of the mods in the pack that add blocks were tried with the code that draws models, in every state. None
of them crash it. These look wrong, the most noticeable ones first:

| Problem | Blocks |
|---|---|
| Invisible at any distance, on purpose | Signs, heads, decorated pots |
| Invisible nearby | Shafts and cogwheels of Copycats+ |
| Only the part that does not move is visible | Single-block propellers, water wheels, mechanical arms, doors |
| As thick as a whole block from far away | Bars, fences, trapdoors, doors, panes, carpets, shafts |

Glass, torches, levers and other small things are left out from far away on purpose. Blocks without a colour on maps, such
as levitite, are only left out if they are glass or fill less than 3/16 of their space.

**Signs, heads and decorated pots** are left out on purpose. Shapes are only drawn up to about 260 blocks away on a screen
of 1080 pixels high, or 180 with a field of view of 90, and a sign is only a few pixels wide there.

**Liquids** cannot be seen through on models, so they do not need to be sorted or drawn separately. Shallow streams are
only shown nearby. **Banners** have the right colour but no patterns, because the server would have to send those.

**Shafts and cogwheels** have an empty model, because Create draws them itself while they turn. The client remembers the
models from before mods replace them, and uses those. They stand still on models, also when the real ones turn.

**Single-block propellers** are not going to turn either. They are hard to see from far away, and each one would be a
separate moving part for the server and the client.

**Chests, beds, shulker boxes and banners** are drawn by code in Minecraft. `FurnitureShapes` puts the same shapes in
the mesh. Their 42 textures are added to the ones of normal blocks, so they do not need separate draw calls. That takes
less than 1 MB of video memory. On an airship with 158 of these blocks and shafts, the mesh gets 3% larger (59,900
instead of 58,000 rectangles), and there is no extra work on the server.

**Copycats** keep the blocks that they imitate in their block entity. For blocks in the tag
`distantships:imitates_blocks`, the server stores the names of those blocks with the model, and nothing else from the
block entity. The client gives them to a new block entity, which tells the block's own model what to look like. That
way, all shapes of Create and Copycats+ work without depending on those mods, except shafts and cogwheels. Reading an
airship with 409 copycats takes 0.8 ms on the server thread, and 2.5 ms the first time.

Known limits: a new material can take 10 minutes to show up, because it does not always count as a change of blocks.
Copycats do not connect their textures the way a player may have set them.

## Milestones

1. Done: draw a simplified model of a real sub-level in singleplayer, following its position and rotation.
2. Done: the server's list of sub-levels, including unloaded ones.
3. Done: networking, tested on a local dedicated server.
4. Done: moving parts, both contraptions and connected sub-levels. Springs and ropes are not shown.
5. Lighting and shaders are done. Voxy's terrain hides models. Still to be tested on a server that sends its
   terrain to AeroSMP's version of Voxy.
6. Done: large numbers of sub-levels, up to tens of thousands.
7. Fix the [blocks that look wrong](#blocks-that-look-wrong). The most noticeable ones are done.
8. Done: [settings](#settings) for players and server owners.

## Open questions

- How small a part must look before it is no longer worth sending or drawing.
