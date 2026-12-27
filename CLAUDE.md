# Distant Ships

NeoForge 1.21.1 mod that shows LODs of Sable sub-levels. Read `docs/design.md` before making design
decisions, and keep it up to date.

- **Server cost comes first.** No per-tick work that scales with ships times players, and no heavy work
  or blocking I/O on the server thread. Never touch the level from another thread.
- **Client-only code goes in the `client` package.** Nothing outside it may refer to it, or to
  `net.minecraft.client`, because that crashes a dedicated server.
- **Prefer APIs and events over mixins.** When a mixin is unavoidable, keep it small and explain why.
- **Do not copy code** from Sable (PolyForm Shield) or SSRD (All Rights Reserved).
- **Use Sable's terms in code**: "sub-level", not "ship". See the terms in `docs/design.md`.
- Versions follow the Aero SMP pack and live in `gradle.properties`.
- Check changes with `./gradlew build runGameTestServer`. Game tests live in `src/gametest`.
- Keep commits small, with one purpose each.
