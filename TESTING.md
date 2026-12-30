# Sponge Planner checks

Run `./gradlew test clientProbeJar` with JDK 25. The unit tests cover six-step reach, nested absorption, candidate ranking, thin flow, hidden refill feeders and per-tick work limits.

The probe JAR is **a test mod**, not an add-on to install for play. To run it, use a separate empty Fabric 26.4.1 instance with a fresh game directory. Install the normal Sponge Planner JAR, the `-probe.jar`, Fabric API, Mod Menu and Cloth Config. Starting the client opens the settings screen, changes the opacity and creates a disposable flat world. A successful run prints `SPONGE PROBE PASS` and quits.

For the vanilla comparison the probe builds each fixture in the integrated world, records the predicted cells, places an ordinary dry sponge, then compares sets of block positions before later water ticks can refill them. Fixtures include a narrow channel, a dense pool, a mixed waterlogged slab/flow/seagrass channel and a chamber with a one-block entrance.

The preview check aims at a dry spot beside water where a nearby placement scores better. It checks the yellow marker during four comparisons, the neutral better-placement label and counts, and persistent survey shortcut without a target, the opacity saved in Cloth, and the unchanged server pool. Blocking the suggested cell must clear that marker as soon as the refreshed candidate list excludes it. Removing the water must update the estimate without moving the crosshair. The test also checks offhand behavior with a bucket, stone, an empty hand and an iron pickaxe, including a real use input that places the offhand sponge. Preview calculations never run on the server. The game probe, and only the game probe, constructs the test fixtures.

## Area mode

Start a second disposable client with the JVM flag `-Dsponge.areaProbe=true`. The probe verifies the survey hint beyond placement reach, surveys connected prismarine basins, moves and looks toward another pool while asserting that the exact original area, route and scan count never change, introduces an unrelated world write, returns, toggles a wall lamp without changing its shape and previews a one-block intake wall, verifies that the forecast leaves it open on the server, changes opacity in Cloth without losing the selection, switches to prismarine, hides and restores the guide with F1, builds the marked wall with a real use-click, then switches back to the sponge and clicks the suggested spot. It checks that water leaves the near room, a waterlogged slab stays in place, and the far pool stays wet. Clearing and deliberately selecting the far pool starts one new survey. It also compares consecutive planned placements with a real sponge in a long closed channel, before later fluid ticks. A separate reservoir waits for normal fluid ticks, then checks that known exposed edges really did refill. A narrow, 27-block channel is split by a real sponge. The plan must keep both remaining pockets and agree with the actual wet positions after each later placement.

The pure fixtures cover limits, occlusions, disconnected pockets, drying the original seed, wet origins, support spots, alternative dividers and joined shoreline segments. The route worker sees only an immutable copy of the survey. It cannot load chunks, read a server level, place a sponge or make any other world change.

## All route markers

Use the separate JVM flag `-Dsponge.routeProbe=true` in a fresh test world. The probe creates a 19 × 19 connected basin, selects it, moves the camera to view the same result, verifies that each of the planned blocks is actually submitted to the world renderer (including the gold next and lighter later sites), and checks the drawn sponge count against the route. It toggles later sites and opacity without changing the route, then clicks two suggested sponges and waits for real server confirmation and normal refill ticks. The old occupied sites disappear; the remaining steps preserve their order and the full survey count does not increase. A real unexpected terrain edit then starts one background survey without blanking the old route, and a manual sponge at a different location starts one more. The preview remains provisional if cells are uncovered or may refill. Set `-Dsponge.poolHalf=16` to test a 33 × 33 basin (1,089 cells). The unit suite also verifies complete planned coverage of that size and consumes each route step without re-ranking.

## Source-aware drainage and HUD position

`-Dsponge.drainageProbe=true` runs actual vanilla source-conversion fixtures with the rule enabled and disabled, a two-source channel and waterlogged slab, then builds an elevated source above a large floor and waits for normal fluid ticks to create its puddle. It uses J to select the connected client-visible water, verifies one planned sponge actually reaches the sole source, measures fractional GUI transforms during small camera motions without a new survey, uses the sponge at the recommended support and waits for the entire actual puddle to decay. `-Dsponge.hudProbe=true` enters the real Cloth overlay configuration, opens the HUD reposition screen, drags the shared panel, tests cancellation and clamping on resize, saves, reloads and resets the stored position.

## Adjustable survey count

`-Dsponge.capProbe=true` tests a 97-block channel and checks that moving along it keeps the route pinned.

## Actual settled-water oracle

`-Dsponge.settlementProbe=true` compares the predicted immediate sponge absorption and every final known fluid level against actual vanilla ticks in 2×2, 10×10 and 33×33 pools with source conversion on/off, and a waterlogged slab fixture. The large route probe disables renewal and matches expected water codes after two real hand placements. Add `-Dsponge.partitionProbe=true` with `-Dsponge.routeProbe=true -Dsponge.poolHalf=16` to test a renewing reservoir that should give useful divider guidance instead of a misleading complete count.

## Unsupported placement

Run the disposable route probe with both `-Dsponge.routeProbe=true` and `-Dsponge.waterClickProbe=true`. It builds a two-layer 5×5 pool, checks the suggested cell has no supporting face on any side, checks disabled targeting, then uses a dry sponge with the normal use key and requires a wet sponge on the integrated server and an advanced route.

## Deep pools

Run the integrated settlement probe with `-Dsponge.settlementProbe=true -Dsponge.deepProbe=true`. With source conversion on, the probe compares center and top-corner placements in 12×12×10 and 16×16×12 pools against vanilla. It also executes the planned two-sponge route in a 3×3×14 shaft, waiting for stable water after each placement.

## Automatic divider layout

Use the disposable client probe with `-Dsponge.gridProbe=true` and `-Dsponge.gridWidth=12` , `16` or `27`. The 16-wide test reselects the divided pool. The 27-wide test covers part of the pool with stone and checks all 8,748 water blocks. It selects the pool from above, checks rendered orange markers and the half-built guide, then builds the remaining walls. The test server places the planned sponges in sequence, allowing at least 75 game ticks per placement and comparing the water level at every surveyed cell. The probe logs intermediate fluid differences, checks the remaining route order each tick, and checks the yellow tracer and final server and client water counts. The faster tick rate applies to this test world.

## Publish a release

Set the `MODRINTH_TOKEN` Actions secret in this repository. It needs project and version read access and permission to create versions for Sponge Planner. Never commit the token.

Set `mod_version` and `minecraft_version` in `gradle.properties`, including dependency pins in `versions.csv`. Wait for the Linux and Windows Build checks, then publish a stable GitHub release with a tag such as `v0.2.7+26.4.1` on the tested master commit. No JAR attachment is needed.

The publishing workflow rebuilds that exact tag, runs tests and launches the production JAR with the separate client probe. Only the verified artifact reaches the publishing job. The job checks Modrinth for the same version, uploads it if new, verifies the downloaded bytes, then adds a Modrinth download link to the GitHub release. The workflow never changes the project's listing status. If it fails, inspect the run and existing Modrinth version before retrying the published tag with the manual workflow.
