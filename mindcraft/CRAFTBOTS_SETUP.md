# CraftBot setup (MINDcraft + local Andy-4)

This folder is [MINDcraft](https://github.com/mindcraft-bots/mindcraft) (develop branch, Oct 2026) set up for a private hosted server, with a local model and extra storage commands. Nothing here needs an API key.

## What was changed from stock MINDcraft

- `settings.js`: host and port read from `server.local.json` (gitignored; create it with `{ "host": "your.server.ip", "port": 25565 }`), `auth: "offline"`, profile `./profiles/craftbot.json`. `allow_insecure_coding` stays **false**, so the bot can't write and run its own code.
- `profiles/craftbot.json`: bot name `CraftBot`, model `ollama/sweaterdog/andy-4:latest` (full Andy-4; fits an RTX 5070's 12 GB).
- `package.json`: mineflayer pinned to `4.33.0`. Stock MINDcraft asks for `^4.33.0`, which now installs 4.39 and breaks its bundled patch. 4.33.0 supports Minecraft up to 1.21.8.
- `src/agent/commands/storage.js` (new) and one line in `src/agent/commands/index.js`: storage commands below.
- `storage_targets.example.json` (new): minimum stock levels for `!stockReport`.
- `src/agent/library/craftbot_skills.js` + `src/agent/commands/tools.js` (new): `!obtainItem`, `!makeTools`, `!unstuck`. `!collectBlocks` in `actions.js` now climbs down from trees when it finishes.
- `profiles/craftbot.json`: the prompt tells the model to use `!obtainItem` instead of crafting step by step, with examples.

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

## Notes

- Your PC has to be on with Ollama and `node main.js` running for the bot to be online.
- If you also play Minecraft on this PC, Andy-4 and the game share the GPU's memory. If things stutter, switch the profile to `ollama/sweaterdog/andy-4:micro-q8_0` (pull it first).
- The storage commands were tested against a simulated chest room, not yet on your server.
