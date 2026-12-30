# Sponge Planner

[![Modrinth downloads](https://img.shields.io/modrinth/dt/6l0MQeif?logo=modrinth&label=Downloads&color=00af5c)](https://modrinth.com/mod/sponge-planner)
[![Modrinth version](https://img.shields.io/modrinth/v/6l0MQeif?logo=modrinth&label=Version)](https://modrinth.com/mod/sponge-planner/versions)
[![Build](https://github.com/AgentKosticka/sponge-planner/actions/workflows/build.yml/badge.svg)](https://github.com/AgentKosticka/sponge-planner/actions/workflows/build.yml)
[![Fabric](https://img.shields.io/badge/Fabric-26.4.1-dbd0b4)](https://fabricmc.net/use/installer/)
![Client only](https://img.shields.io/badge/Environment-Client%20only-4078c0)
![All rights reserved](https://img.shields.io/badge/License-All%20rights%20reserved-lightgrey)

Sponge Planner is a client-side Fabric mod that helps you find where to place sponges when draining pools, rooms and ocean monuments.

[![Numbered sponge drainage route](https://cdn.modrinth.com/data/6l0MQeif/images/0550c0765d9ba8ef80ecad879d77ff79a0021dbe.webp)](https://modrinth.com/mod/sponge-planner)

*Yellow marks the next sponge; numbered boxes mark later placements. This example uses a world with source regeneration disabled.*

## Controls

- **Hold a dry sponge and aim:** yellow marks the suggested placement, blue shows the estimated absorption area and orange marks exposed refill edges.
- **J:** survey a connected body of water. The HUD estimates the sponge count and remaining water; numbered in-world markers show the route, with #1 highlighted.
- **Sneak + J:** preview temporary dividers. Orange crosses show where to place solid blocks. Build the divider before following the sponge route.

Press J again to clear the selected area. You place every sponge and divider yourself.

## Water planning

The planner distinguishes sources from flowing water and accounts for refill. It aims to drain the source rather than waste sponges on a puddle fed by it. Plans stay selected as you move or look away, and update when drainage or terrain changes.

Unloaded chunks and server-specific water rules can make estimates incomplete. See the [planning notes](docs/MECHANICS.md) for details.

## Installation

[**Download on Modrinth**](https://modrinth.com/mod/sponge-planner/versions). Requires Minecraft Java 26.4.1, Fabric Loader 0.20.1+ and [Fabric API](https://modrinth.com/mod/fabric-api). No server mod is needed.

[Mod Menu](https://modrinth.com/mod/modmenu) and [Cloth Config](https://modrinth.com/mod/cloth-config) provide in-game settings, including keybinds and **Overlay → Reposition HUD**.

## Build from source

Use JDK 25 and `./gradlew build` (`gradlew.bat build` on Windows). The production JAR is in `build/libs/`. See [TESTING.md](TESTING.md) for client checks.

AI tools assisted with implementing and reviewing code, and refining project text. All rights reserved.
