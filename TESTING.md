# Sponge Planner checks

Run `./gradlew test clientProbeJar` with JDK 25. The unit tests cover six-step reach, nested absorption, candidate ranking, thin flow, hidden refill feeders and per-tick work limits.

The probe JAR is **a test mod**, not an add-on to install for play. To run it, use a separate empty Fabric 26.4.1 instance with a fresh game directory. Install the normal Sponge Planner JAR, the `-probe.jar`, Fabric API, Mod Menu and Cloth Config. Starting the client opens the settings screen, changes the opacity and creates a disposable flat world. A successful run prints `SPONGE PROBE PASS` and quits.

For the vanilla comparison the probe builds each fixture in the integrated world, records the predicted cells, places an ordinary dry sponge, then compares sets of block positions before later water ticks can refill them. Fixtures include a narrow channel, a dense pool, a mixed waterlogged slab/flow/seagrass channel and a chamber with a one-block entrance.

The preview check aims at a dry spot beside water where a nearby placement scores better. It checks the yellow marker during four comparisons, the on-screen position of the direction hint and counts, the opacity saved in Cloth, and the unchanged server pool. Blocking the suggested cell must clear that marker as soon as the refreshed candidate list excludes it. Removing the water must update the estimate without moving the crosshair. The test also checks offhand behavior with a bucket, stone, an empty hand and an iron pickaxe, including a real use input that places the offhand sponge. Preview calculations never run on the server. The game probe, and only the game probe, constructs the test fixtures.
