# Design

This describes the plan. Update it when a decision changes.

## The problem

Sable only keeps a ship loaded while the chunk it is in is loaded on the server, and only sends ships
within its tracking range (320 blocks by default). A ship that is sent arrives with all its chunks,
and its movement is updated every tick. Raising that range makes every distant ship as expensive as a
nearby one.

## The approach

Sable keeps handling nearby ships. Beyond its range, this mod shows a simplified model instead.

**Server**

- Keeps a list of ships: position, rotation and a simplified model. The list is separate from Sable's
  loaded ships, so an unloaded ship stays visible at its last known position.
- Builds a model once, and again only after the ship's blocks change. Blocks are read on the server
  thread; the model is built on another thread.
- Sends a model once, and spreads large amounts over time. Movement is sent less often for ships that
  are further away, and not at all for ships that do not move.

**Client**

- Saves models on disk, so rejoining does not download them again.
- Draws each distant ship as one mesh and smooths its movement between updates.
- Hides the simplified ship while Sable shows the real one.

## Milestones

1. Singleplayer: draw a simplified model of a real ship, following its position and rotation.
2. The server's ship list, including unloaded ships.
3. Networking, tested on a local dedicated server.
4. Blending with Voxy's terrain and with Iris shaders.

## Open questions

- How to share depth with Voxy, so terrain hides the ships behind it.
- How to work next to SSRD, which extends the range of full ships.
- How large models are in practice, and how much detail is worth sending.
