# Sponge Planner

Hold a dry sponge and aim at a block near water. Yellow marks the suggested sponge position. Blue cells show water it should absorb; orange cells have water left above or beside them that could flow back. The mod never places the sponge. Use your main hand, or hold the sponge in your offhand with an empty main hand or an ordinary pickaxe.

By default the planner compares the aimed placement with up to eight nearby sight lines within your normal reach. If a nearby placement scores better, a hint below the crosshair points toward the yellow block. Aim at that block before placing the sponge; the mod never redirects a click. The ranking counts cells with no exposed refill edge and no unchecked feeder. For equal scores it prefers the larger drain, then a full view; otherwise the aimed placement wins a tie. For the exact block under your crosshair, switch off **Compare nearby placements**.

Install the JAR on the client with Minecraft Java 26.4.1, [Fabric Loader](https://fabricmc.net/use/installer/) 0.20.1 or later, and [Fabric API](https://modrinth.com/mod/fabric-api). No server mod is needed. Add [Mod Menu](https://modrinth.com/mod/modmenu) and [Cloth Config](https://modrinth.com/mod/cloth-config) to change the preview under **Mods → Sponge Planner → Configure**. Rebind the area key in the settings screen or Minecraft's Controls menu. The separate key for switching off the entire preview starts unbound. F1 hides the forecast and pauses its work without losing your area.

## Drain a room, not just one spot

1. Hold a dry sponge, point at the water in the room you want to empty, and press **J**. The survey follows connected, visible water once. You don't need to mark corners. Walking, turning, looking at another pool, switching tools or hiding the HUD does not change the recommended placement. Only actual changes to the surveyed water or its known boundary trigger a new forecast. Press **J** to clear and select again from a different angle. The key hint also appears when the water is beyond normal placement reach, up to 16 blocks away. A teal line follows its surface; orange means the water continues past the survey.
2. Follow the **yellow** marker. The small white cross marks the support face to click. If it's out of reach, move closer. When the label reads **Placement lined up**, use the sponge normally. If the support opens or toggles, the hint asks you to sneak first. Chalk marks with two or three stripes show possible later placements. Only the first placement is a recommendation for the current pool.
3. For two basins joined by a narrow opening, **sneak + J** previews a temporary divider when the planner finds one. Orange crosses mark where to build. Switch to solid building blocks and the crosses stay visible; the count drops as you fill them in. Yellow forecasts the room on your side *if* you put the divider in. Sneak + J switches back without changing a block.
4. The plan updates when surveyed water or its known boundary actually changes. If a sponge leaves two puddles in the same room, both stay in the count. Swap to building blocks to close the opening, or mine a wet sponge to collect it; holding a dry sponge again resumes the same area. Press **J** to clear it. To survey the other side, clear and select that side.

The radius starts at 10 blocks in each direction and the survey stops at 768 water cells. Change the radius under **Water area**. Saving display settings keeps both the current area and the route. Changing the survey radius explicitly starts a new survey. A wall, missing chunk or unverified waterlogged block marks a partial view. A larger connected ocean isn't a single room to drain: the label tells you when water continues outside the survey. The route compares up to 56 usable positions and estimates at most eight placements. It doesn't use your inventory. Later steps assume the water hasn't flowed back, so they aren't a guarantee of how many sponges you'll need.

## What the counts mean

Vanilla searches within six face-to-face steps, counting up to 64 water cells per pass. During ordinary hand placement, removing the first water cell can notify the still-dry sponge and start a second pass. A single sponge can drain more than 64 cells. The ordinary aim preview counts absorbed neighbors. The area planner also counts water displaced by the sponge itself. A waterlogged slab counts as one water cell; the slab stays in place. The estimate includes flowing water, vanilla waterlogged blocks, bubble columns, kelp and seagrass.

**Partial view** means a wall, an unloaded area or an unsupported pickup block kept the planner from checking the whole result. Hidden cells aren't included. Near a traversal limit, unseen water can also change *which* visible cells the game drains. The preview doesn't use server data.

Orange marks an exposed edge, not every cell that will eventually refill. Later fluid ticks, source creation, waterlogged-block face shapes, plants breaking their neighbors and servers with different rules can change what stays dry. The ranking compares the placements sampled near your aim; it does not search the whole monument. Sneak to place against a block that would otherwise open a menu.

## Build

Use JDK 25 and `./gradlew build` (`gradlew.bat build` on Windows). The installable file is `build/libs/sponge-planner-0.1.3+26.4.1.jar`. Game and mod dependency pins are in `versions.csv`.
