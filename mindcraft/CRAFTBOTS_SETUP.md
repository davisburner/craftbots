# CraftBot setup (MINDcraft + a local model)

This folder is [MINDcraft](https://github.com/mindcraft-bots/mindcraft) (develop branch, Oct 2026) set up for a private hosted server, with a local model and extra storage commands. Nothing here needs an API key.

## What was changed from stock MINDcraft

- `settings.js`: host and port read from `server.local.json` (gitignored; create it with `{ "host": "your.server.ip", "port": 25565 }`), `auth: "offline"`, profile `./profiles/craftbot_qwen.json` (qwen3:8b; `craftbot.json` is the older Andy-4 profile), `num_examples` 3. `allow_insecure_coding` stays **false**, so the bot can't write and run its own code.
- `package.json`: mineflayer pinned to `4.33.0`. Stock MINDcraft asks for `^4.33.0`, which now installs 4.39 and breaks its bundled patch. 4.33.0 supports Minecraft up to 1.21.8.
- New files in `src/agent/`: `commands/storage.js`, `commands/tools.js`, `craftbot_thinking.js` (the "Thinking..." name tag), and in `library/`: `craftbot_skills.js` (recipe planner, exploring, home, furnaces), `craftbot_structures.js` (village houses), `craftbot_settlement.js` (helping the Settlements plugin), `craftbot_explore.js` (long trips, structures, scouting, maps).
- Small hooks in stock files: `commands/index.js` (registers the new commands), `commands/actions.js` (crafting, smelting, chests and `!equip` go through the planner), `modes.js` (gentler unstuck, retreat when hurt, `night_return` and `settlement_helper` modes), `agent.js` (Thinking tag, one retry on an empty reply).
- `craftbots_update_profiles.mjs`: adds the prompt guidance and chat examples for all of these commands to both profiles. Run `node craftbots_update_profiles.mjs` after updating the code.

## One-time setup on your PC

1. **Node.js 22 LTS**. MINDcraft's README says 18 or 20, but the Minecraft libraries it now installs (mineflayer 4.33, minecraft-protocol 1.68) require Node 22 or newer. Avoid 24+, which can break MINDcraft's native modules. Get it from https://nodejs.org. In the installer, tick **"Automatically install the necessary tools"**. Check with `node -v`; it should start with `v22`.
2. **Ollama** with the models. You already have Andy-4; check the exact name with `ollama list`. If it isn't `sweaterdog/andy-4:latest`, put the name you see into `profiles/craftbot.json` after `ollama/`. Also run:
   ```
   ollama pull embeddinggemma
   ```
3. In this folder (`C:\path\to\CraftBots\mindcraft`), run:
   ```
   npm install
   ```
   It should end with `patch-package finished` and no errors.
4. **Server**: in `server.properties` on Akliz set `online-mode=false` and `white-list=true`, restart, then in the console `whitelist add CraftBot` (plus you and your friends). Minecraft **1.21.4 or 1.21.6** is safest.
5. **Server addresses**: create `server.local.json` in this folder (it's gitignored):
   ```
   { "use": "akliz",
     "servers": {
       "akliz": { "host": "your.server.ip", "port": 12345 },
       "local": { "host": "localhost", "port": 25565 } } }
   ```
   A test server needs `online-mode=false` too, or the bot can't log in.
6. Optional: in `settings.js`, set `"only_chat_with": ["YourName"]` so the bot only takes orders from you.

## Run

1. Make sure Ollama is running (it starts with Windows by default; look for its tray icon).
2. Double-click `start-akliz.bat` (hosted server) or `start-local.bat` (your own test server).
   Or in this folder: `node main.js` (uses the `"use"` entry in `server.local.json`).
3. A browser tab opens at http://localhost:8080 (the MindServer UI). The bot joins the server and says hello.

Then talk to it in Minecraft chat in plain English, e.g. "CraftBot, collect 32 oak logs", "come here", "put everything in storage".

## Crafting and recovery commands

| Command | What it does |
|---|---|
| `!obtainItem("wooden_axe", 1)` | Gets any item from scratch. It reads the recipe from the game data, works out what's missing (planks, sticks, a crafting table, cobblestone, a pickaxe to mine it with, a furnace and fuel for ingots), and does it all in order. It picks the wood type that's actually nearby. |
| `!makeTools("stone")` | Pickaxe, axe, sword and shovel of `wooden`, `stone`, `iron` or `diamond`. |
| `!unstuck` | Climbs down from a tree, digs to the surface if boxed in, and steps to open ground. |

It never breaks crafting tables, furnaces, chests, planks, slabs, stairs or `_block` blocks to get materials. It does chop logs, so keep it away from log-built houses.

## Storage commands

The model chooses these when you ask for them in plain English. You can also type them yourself.

| Command | What it does |
|---|---|
| `!setStorage` | Stand in the middle of your chest room and run this once. Chests, trapped chests and barrels within 12 blocks count as storage. |
| `!depositAll` | Walks to storage and puts everything except tools, armor, torches and food into the chest that already holds that item (most-stocked first), otherwise into the emptiest chest. |
| `!fetch("iron_ingot", 16)` | Searches every chest in storage and takes that many. |
| `!sortStorage` | Moves stray stacks so each item type lives in one chest (the one that already has the most). |
| `!stockReport` | Totals everything stored. If you copy `storage_targets.example.json` to `storage_targets.json` and edit it, it also lists what's below target. |

The storage spot is remembered while the bot runs. To keep it between restarts, set `"load_memory": true` in `settings.js`.

## Furnaces, home and houses

| Command | What it does |
|---|---|
| `!putInFurnace("raw_iron", 8)` | Puts items in a furnace (the input slot, or fuel if it's fuel). Places a furnace if none is near. |
| `!prepareForTrip` | Takes a sword, armor, food and torches from nearby chests before a trip. |
| `!setHome` / `!goHome` | Saves home (kept after restarts) and goes back. It also heads home at dusk when idle. |
| `!buildHouse("small_house")` | Builds a vanilla plains village house in front of it, gathering every material first. Also `small_house_2`..`4`, `medium_house`, `big_house`. Run it again after an interruption to finish the same house. |

## Exploring

CraftBot doesn't use `/locate`. It explores on foot with some general know-how: ores at the depths where they're common, animals and blocks in the biomes where they spawn (sheep on plains, sand in deserts, clay in swamps...), and structures recognized by their blocks (a bell for a village, blue terracotta for a desert temple, trial spawners for trial chambers, and so on). Every 10 seconds it notes what's around it (ores, trees, sand, animals, biomes, structures) in `bots/CraftBot/craftbot_seen.json`, and goes back to those spots first when it needs something.

| Command | What it does |
|---|---|
| `!whereSeen("sheep")` | Where it remembers seeing something, nearest first, with distance and direction. |
| `!whatSeen` | Everything it remembers seeing, grouped. |
| `!findStructure("village")` | Goes to a remembered one, or explores toward the right biome until it spots one. Works for village, desert_temple, jungle_temple, witch_hut, igloo, pillager_outpost, ocean_monument, woodland_mansion, mineshaft, ruined_portal, ancient_city, trial_chambers, trail_ruins, and biomes like desert or cherry_grove. Not strongholds (they need eyes of ender) or buried treasure. |
| `!scout("diamond_ore")` | Looks for a block without mining it, then reports and saves where it is. |
| `!markPlace("mine")`, `!goToPlace("village")`, `!listPlaces` | Saved places, kept after restarts. Structures it spots are saved automatically. |
| `!fillMap` | Makes a map (paper and a compass), walks the 128 x 128 area it covers so it fills in, then gives it to you. |

## Settlements plugin

| Command | What it does |
|---|---|
| `!settlementStatus("")` | Workers and what they're doing, unfinished orders, building sites, and which tools workers want. `""` means the nearest settlement. |
| `!helpSettlement("")` | Brings what orders and building sites are missing (up to 64 of each per run) to settlement storage, hands workers the tools they ask for, and keeps a spare stone axe, pickaxe, hoe and shovel in storage. |
| `!giveWorker("Worker2", "stone_hoe")` | Gives a worker an item, like sneak + right-click: a tool, chest, crafting_table, furnace or brick picks its job. Needs Settlements 0.6.1+ (`/worker equip`). |
| `!settlementOrder("", "oak_planks", 64)` | Places a `/settle order`. 0 cancels. |
| `!setMode("settlement_helper", true)` | Every 10 minutes when idle (and not at night), checks the nearest settlement within 200 blocks and helps if anything is short. Off by default. |

### Manager (Settlements 0.8.0+)

| Command | What it does |
|---|---|
| `!manageSettlement("Riverside", true)` | CraftBot becomes the settlement's manager (`/settle manager`), so worker problem reports come to it. Every 3 minutes, or right after a report, it assigns workers with no zone to the least busy zone of their type, gives workers without a chest the storage chest, puts homeless workers in free house beds, and tells you about problems it can't fix (at most every 10 minutes each). When idle in daytime it hands out tools and brings materials for orders and building sites. It keeps managing after a restart. `false` stops it. |
| `!managerReport` | Who's doing what, orders, building sites, beds and tools wanted. |
| `!settlementBuild("hut", "house")` | Places a construction site for a saved blueprint in front of it, facing the way it looks. Builders (a worker with a brick) build it. |
| `!settlementZone("field", "farm", 21)` | Marks a forest, farm, mine or dig zone centred on it. |

CraftBot reads the plugin through its own `/settle` and `/worker` commands (and `/settle api` for managing), so it must be op.

## Notes

- Your PC has to be on with Ollama and `node main.js` running for the bot to be online.
- If you also play Minecraft on this PC, Andy-4 and the game share the GPU's memory. If things stutter, switch the profile to `ollama/sweaterdog/andy-4:micro-q8_0` (pull it first).
- The storage commands were tested against a simulated chest room, not yet on your server.
