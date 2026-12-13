# CraftBots

Minecraft bots and villager workers for a private Java Edition 1.21.6 server.

| Folder | What it is |
|---|---|
| `mindcraft/` | [MINDcraft](https://github.com/mindcraft-bots/mindcraft) AI player bot (CraftBot) running a local Ollama model, with extra storage and crafting commands. See `mindcraft/CRAFTBOTS_SETUP.md` |
| `settlements/` | Paper plugin: villagers that do jobs based on the items you give them. See `settlements/README.md` |
| `server-tools/` | Scripts to upload files to the hosted server over SFTP (credentials stay on the PC, never in git) |
| root (`bot.js`) | The first, simpler helper bot (below) |

---

# CraftBots: Minecraft helper bot

A helper bot for a Java Edition server. It joins as a normal player, so everyone can see it, walk up to it, and give it commands in chat.

Built with [Mineflayer](https://github.com/PrismarineJS/mineflayer) 4.39 (supports Java Edition 1.8.8 through 26.1) plus pathfinder, collectblock and tool plugins.

## What it can do

Type these in Minecraft chat (default prefix `!`):

| Command | What it does |
|---|---|
| `!help` | Lists the commands |
| `!come` | Walks to you |
| `!follow [player]` | Follows you, or the named player, until `!stop` |
| `!stop` | Stops whatever it is doing |
| `!wood [n]` | Chops n logs nearby (default 10, max 64) and picks them up |
| `!mine <block> [n]` | Mines n of a block, e.g. `!mine iron_ore 5` (also finds deepslate variants) |
| `!give <item\|all> [n]` | Walks to you and tosses items, e.g. `!give oak_log 16` or `!give all` |
| `!inv` | Lists what it is carrying |
| `!where` | Says its coordinates |

It picks the best tool in its inventory for each block, digs and pillars to reach things, respawns after dying, and reconnects if the server restarts. Give it an axe and a pickaxe for faster work; it can't mine ores that need a pickaxe without one.

## Setup

1. Install [Node.js](https://nodejs.org) **22 or newer** (`node -v` to check).
2. In this folder, run:
   ```
   npm install
   ```
3. Copy `config.example.json` to `config.json` and edit it:

   | Setting | Meaning |
   |---|---|
   | `host` | Server address, e.g. `192.168.1.50` or `play.example.net`. Use `localhost` if the server runs on the same PC. |
   | `port` | Server port, normally `25565` |
   | `username` | The bot's in-game name (offline mode) or your Microsoft account email (online mode) |
   | `auth` | `"offline"` or `"microsoft"`, see below |
   | `version` | e.g. `"1.21.4"`, or `false` to auto-detect |
   | `owners` | Player names allowed to command the bot, e.g. `["Steve"]`. Empty means anyone. |
   | `prefix` | Chat prefix for commands, default `"!"` |
   | `reconnect` | Reconnect automatically when disconnected |

   Every setting can also be given as an environment variable instead: `MC_HOST`, `MC_PORT`, `MC_USERNAME`, `MC_AUTH`, `MC_VERSION`, `MC_OWNERS` (comma separated), `MC_PREFIX`.

### Offline vs online mode

Check `online-mode` in your server's `server.properties`.

- **`online-mode=false`**: set `"auth": "offline"`. The bot can use any name and needs no account. Easiest for a private server.
- **`online-mode=true`**: Minecraft checks every player against a real Microsoft account, so the bot needs its own Java Edition account. Set `"auth": "microsoft"` and `"username"` to that account's email. On first run the console prints a link and a code; open the link, sign in, and the token is cached in `nmp-cache/` so you only do it once. Don't use your own account for the bot if you want to play at the same time, since one account can only be online once.

If the server has a whitelist, add the bot: `/whitelist add HelperBot`.

## Run

```
npm start
```

You should see `[bot] Joined ...` in the console and the bot greets the server in chat. Press Ctrl+C to stop it.

## Notes

- Commands from anyone are accepted until you fill in `owners`. Set it if others play on the server.
- The bot only searches for blocks within 64 blocks of itself, and can only see players within render distance.
- Server plugins that change chat format can stop the bot from reading commands. If it never responds, tell me what server software you run (Vanilla, Paper, Spigot, Fabric).
