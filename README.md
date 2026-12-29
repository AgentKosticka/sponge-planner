# Sponge Planner

Hold a dry sponge and aim at a block near water. Yellow marks the suggested sponge position. Blue cells show water it should absorb; orange cells have water left above or beside them that could flow back. The mod never places the sponge. Use your main hand, or hold the sponge in your offhand with an empty main hand or an ordinary pickaxe.

By default the planner compares the aimed placement with up to eight nearby sight lines within your normal reach. If a nearby placement scores better, a hint below the crosshair points toward the yellow block. Aim at that block before placing the sponge; the mod never redirects a click. The ranking counts cells with no exposed refill edge and no unchecked feeder. For equal scores it prefers the larger drain, then a full view; otherwise the aimed placement wins a tie. For the exact block under your crosshair, switch off **Compare nearby placements**.

Install the JAR on the client with Minecraft Java 26.4.1, [Fabric Loader](https://fabricmc.net/use/installer/) 0.20.1 or later, and [Fabric API](https://modrinth.com/mod/fabric-api). No server mod is needed. Add [Mod Menu](https://modrinth.com/mod/modmenu) and [Cloth Config](https://modrinth.com/mod/cloth-config) to change the preview under **Mods → Sponge Planner → Configure**. Both the settings screen and Minecraft's Controls menu have a toggle key; it starts unbound.

## What the counts mean

Vanilla searches within six face-to-face steps, counting up to 64 water cells per pass. During ordinary hand placement, removing the first water cell can notify the still-dry sponge and start a second pass. A single sponge can drain more than 64 cells. The placement cell itself does not count: the sponge replaces it. The estimate includes flowing water, vanilla waterlogged blocks, bubble columns, kelp and seagrass.

**Partial view** means a wall, an unloaded area or an unsupported pickup block kept the planner from checking the whole result. Hidden cells aren't included. Near a traversal limit, unseen water can also change *which* visible cells the game drains. The preview doesn't use server data.

Orange marks an exposed edge, not every cell that will eventually refill. Later fluid ticks, source creation, waterlogged-block face shapes, plants breaking their neighbors and servers with different rules can change what stays dry. The ranking compares the placements sampled near your aim; it does not search the whole monument. Sneak to place against a block that would otherwise open a menu.

## Build

Use JDK 25 and `./gradlew build` (`gradlew.bat build` on Windows). The installable file is `build/libs/sponge-planner-0.1.1+26.4.1.jar`. Game and mod dependency pins are in `versions.csv`.
