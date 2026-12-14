# Settlements: villager workers

A Paper plugin for Minecraft 1.21.6. Villagers do real jobs, and **the items you hand
them decide which jobs** (like the old Clay Soldiers mod). Give one an axe and it cuts
trees; add saplings and it replants; give it a hoe and seeds and it farms too. No AI model
is involved yet. It's plain game logic.

The ready-to-use plugin file is `dist/settlements-0.8.1.jar`. You don't have to
build anything to try it.

---

## Part A: Set up a local test server (one time, about 15 minutes)

We test on your own PC first so nothing can break the Akliz world.

### 1. Install Java 21

Paper 1.21.6 needs Java 21. The copy of Java inside the Minecraft launcher can't be used for this.

1. Open PowerShell and type `java -version`. If it says `21` (or higher), skip to step 2.
2. Go to https://adoptium.net/temurin/releases/?version=21, choose **Windows, x64, JDK, .msi**, and download it.
3. Run the installer. On the "Custom Setup" screen, set **Add to PATH** and **Set JAVA_HOME variable** to
   "Will be installed on local hard drive".
4. Close PowerShell, open a new one, and check `java -version` again.

### 2. Download Paper 1.21.6

1. Go to https://papermc.io/downloads/all, pick **1.21.6**, and download the newest build.
2. Make a folder for the test server and put the jar there, renamed to `paper.jar`:

```powershell
mkdir C:\path\to\CraftBots\settlements\run
# move the downloaded file into that folder, then:
cd C:\path\to\CraftBots\settlements\run
Rename-Item (Get-ChildItem paper-*.jar).Name paper.jar
```

### 3. First start (accept the EULA)

```powershell
cd C:\path\to\CraftBots\settlements\run
java -Xmx4G -jar paper.jar --nogui
```

It stops right away and creates `eula.txt`. Open that file in Notepad, change
`eula=false` to `eula=true`, save it.

### 4. Add the plugin and start for real

```powershell
cd C:\path\to\CraftBots\settlements\run
mkdir plugins -Force
copy ..\dist\settlements-0.8.1.jar plugins\
java -Xmx4G -jar paper.jar --nogui
```

Wait for `Done (...)! For help, type "help"`. You should also see
`[Settlements] Settlements enabled.` in the log.

In that same window type `op YourMinecraftName` and press Enter, so you have admin rights.

To stop the server later, type `stop` in that window.

### 5. Join it

Open Minecraft 1.21.6 > Multiplayer > Direct Connection > `localhost`.

---

## Part B: Hire workers

### Items and the jobs they unlock

Sneak (Shift) + right-click a villager while holding the item.

| Item | Job | Needs |
|---|---|---|
| Axe | Cuts natural trees in the area, picks up logs, apples, sticks, saplings | work area, chest |
| + Saplings | Also replants where it cut a tree | |
| Hoe | Harvests ripe wheat, carrots, potatoes, beetroot | work area, chest |
| + Seeds (wheat seeds, carrots, potatoes, beetroot seeds) | Also plants empty farmland, and turns dirt or grass within 4 blocks of water into farmland | |
| Pickaxe | Mines stone, ores and other pickaxe blocks inside the box, top layer first | work area, chest |
| Shovel | Digs dirt, sand, gravel and other shovel blocks inside the box, top layer first | work area, chest |
| Chest (or barrel) | Courier: carries everything from a pickup chest to its delivery chest | pickup chest, delivery chest |
| Crafting table | Crafter: makes the settlement's orders out of what's in storage (Part E) | a settlement, delivery chest |
| Brick | Builder: builds the settlement's construction sites from blueprints (Part F) | a settlement, materials in storage |
| Furnace | Smelter: runs a furnace, fed from its pickup chest and the settlement's orders (Part E) | a furnace as workstation, delivery chest |

- Items combine. A villager with an axe **and** a hoe farms when crops are ripe and cuts trees
  in between, swapping tools in its hand. Its name tag shows what it's doing.
- A tool goes in its hand if the hand is free, otherwise into its 8-slot inventory.
- Workers only accept tools, saplings, seeds, chests, crafting tables and furnaces, and only pick up items their jobs use.
- `/worker equip <worker>` does the same as sneak + right-click with the item in your hand
  (for bots or anyone who'd rather type). The worker must be within 6 blocks.
- They keep up to 16 saplings and 16 of each seed for planting. Everything else goes to the chest.
- Tools wear out. When one breaks, the worker tells you in chat and keeps doing its other jobs.
  If a matching tool is in storage, it walks over and takes it (Part E).

### Setting one up

1. Sneak + right-click a villager with a tool or chest. It becomes a worker (`Worker1`, `Worker2`, ...)
   and is selected for the commands below. To select a different one later, sneak + right-click it
   with an empty hand (that also takes back the tool it's holding), or use `/worker select`.
2. For axe, hoe, pickaxe or shovel jobs: look at one corner and type `/worker pos1`, then look at the
   opposite corner and type `/worker pos2`.
   - Trees and crops: anything above the ground between the corners counts (up to 48 blocks up).
   - Mining and digging: only the exact box between the two corners, at most 6 layers deep (`max-dig-height`).
     Mark the corners at the top and bottom of what you want cleared.
3. Look at the chest it should deliver to and type `/worker chest`.
4. Couriers only: look at the chest to collect from and type `/worker pickup`.
5. `/worker start`.

### Try a chain (preview of Phase 5)

Give `Worker1` an axe, with its chest set to a "collection" chest by the forest. Give `Worker2` a chest
item, set its `pickup` to that collection chest, and its `chest` to a warehouse chest farther away.
The lumberjack fills the collection chest and the courier moves the wood to the warehouse.

### Commands

| Command | What it does |
|---|---|
| `/worker start` / `/worker stop` | Put the selected worker on or off duty |
| `/worker status` | What it can do, its tool's durability, what it carries, area, chests, last report |
| `/worker list` | All workers |
| `/worker select` | Select the worker you're looking at (or `/worker select Worker1`) |
| `/worker pos1`, `/worker pos2` | Corners of the work area (the block you're looking at) |
| `/worker chest` | The chest or barrel it delivers to |
| `/worker pickup` | The chest or barrel a courier collects from |
| `/worker unequip` | Take back everything it holds and carries |
| `/worker create [name]` | Make the villager you're looking at a worker without giving it anything yet |
| `/worker remove` | Make it a normal villager again; you get its items back |
| `/worker reload` | Reload `config.yml` (operators only) |

### Where things are saved

All in `run\plugins\Settlements\`:
- `workers.yml`: every worker's job (survives restarts). Workers from version 0.1 carry over.
- `config.yml`: settings. A new install writes the new options; an existing config keeps working
  without them (the defaults are used).
- `events.jsonl`: a log of every report, one per line. The AI manager will read this in Phase 4.

---

## Part C: Settlements (Phase 3)

A settlement groups workers, named work zones and storage in one place, so each worker
can have a different zone per job (for example: farm in "wheatfield", chop in "northwoods").

### Set one up

1. Stand in the middle of your village (or look at its bell) and type `/settle create Riverside`.
   That makes a 97 x 97 block settlement (radius 48). Add a number for a different size:
   `/settle create Riverside 64` (max 128).
2. **Zones.** Look at one corner and type `/settle pos1`, then the opposite corner and `/settle pos2`. Then:
   `/settle zone northwoods forest` (types: `forest`, `farm`, `mine`, `dig`). Make as many as you like.
3. **Storage.** Look at a chest and type `/settle storage warehouse`.
4. **Workers.** A villager you hire inside the settlement joins it automatically. For existing workers,
   select one and type `/worker join` (it joins the settlement it's standing in) or `/worker join Riverside`.
5. Give each worker zones and a chest by name:
   `/worker assign northwoods`, `/worker assign wheatfield`, `/worker chest warehouse`.
   A worker uses one zone per type; assigning a new forest replaces its old forest.
   (A worker without a zone of the right type still uses its own `/worker pos1`/`pos2` area.)
6. **Home and workstation (optional).** Look at a bed and type `/worker home`: the worker stops at night,
   walks to that bed and sleeps, and goes back to work in the morning. Look at any block (a crafting table,
   a lectern...) and type `/worker workstation`: the worker waits there when it has nothing to do.

### See what's going on

| Command | What it shows |
|---|---|
| `/settle info` | Boundary, zones, storage, and every worker with its state and zones |
| `/settle stock` | Everything in all the settlement's storage chests added up |
| `/settle list` | All settlements |

Other commands: `/settle unzone <name>`, `/settle unstorage <name>`, `/settle remove` (founder or op only;
workers keep their items).

Settlements are saved in `plugins\Settlements\settlements.yml`.

## Part D: The Settlement Wand

Type `/settle wand` to get it (a glowing blaze rod). Hold it and:

| Do this | What happens |
|---|---|
| Right-click a villager | Selects that worker. A villager that isn't a worker yet gets hired (and joins the settlement it's in) |
| Sneak + right-click a villager | Selects it and opens its menu |
| Left-click a block | Corner 1 of a selection |
| Right-click a block | Corner 2. The selection is outlined in green sparkles while you hold the wand |
| Right-click a chest or barrel | Chest menu: make it the selected worker's delivery or pickup chest, or register it as settlement storage |
| Right-click a bed | Makes it the selected worker's home |
| Sneak + right-click anywhere else | The selected worker's menu (or the main menu if none is selected) |

The selected worker has a small green sparkle above its head.

**Worker menu:** start/stop, pick its zones (click to assign or remove), join a settlement, pick its delivery
or pickup chest from the settlement's storage, set its workstation (then right-click the block), use your
corners as its own area, full status, take back all its items, fire it.

**Main menu:** list of all workers, settlement info, found a settlement where you stand, make a zone from your
corners (pick forest, farm, mine or dig), settlement stock, clear corners.

When something needs a name (a settlement, zone or storage), the menu closes and you type the name in chat.
Type `cancel` to back out.

The wand can't break blocks, so left-clicking is always safe.

## Part E: Production chain (Phase 5)

Workers now feed each other. You tell the settlement what to keep in stock, and crafters
and smelters make it out of what the other workers bring in.

### Orders

Stand inside the settlement and type:

```
/settle order oak_planks 64
/settle order stick 32
/settle order iron_ingot 32
/settle orders            (shows have / want for each)
/settle order stick 0     (cancels)
```

Use the Minecraft item name (Tab completes it). "Stock" means everything in the settlement's
named storage chests plus the worker's own chests.

### Crafter (crafting table)

1. Give a worker a **crafting table** (sneak + right-click). It needs to be in the settlement
   and have a delivery chest, ideally a registered storage chest.
2. Optional: look at a crafting table and type `/worker workstation`. It crafts there.
   Without one it crafts standing at its delivery chest.
3. `/worker start`. When an order is short, it walks to the storage that has the ingredients,
   takes them, crafts (up to 8 crafts a second), and delivers the result. Crafted tools and
   weapons always go to storage; they never become the crafter's own tools.

It works out missing steps by itself. With only oak logs in storage and an order for 2
wooden pickaxes, it makes planks first, then sticks, then the pickaxes, delivering each step
to storage in between. It never uses up an item that has its own order unless storage holds
more than that order asks for, so two orders don't eat each other.

### Smelter (furnace)

1. Place a furnace. Give a worker a **furnace** item, look at the placed furnace and type
   `/worker workstation`, and give it a delivery chest.
2. Things to smelt come from two places: everything smeltable in its **pickup chest**
   (`/worker pickup`), and inputs for the settlement's orders (raw iron for an iron ingot
   order, logs for a charcoal order, and so on) from storage.
3. Fuel comes from storage: coal or charcoal first, then planks, then logs.
4. It loads the furnace, waits, takes the output and delivers it. The real furnace does the
   cooking, so you can watch it work.

### Restocking

Workers with tool jobs remember them. If an axe, hoe, pickaxe or shovel breaks and storage
has another one, the worker fetches it and carries on. Farmers that run low on seeds and
lumberjacks that run out of saplings also fetch more from storage. Taking a tool back from a
worker (empty hand + sneak + right-click, or `/worker unequip`) makes it forget that job.

### A full chain to try

Lumberjack (axe + saplings, forest zone) delivers logs to storage `main`. A crafter in the
same settlement with orders `oak_planks 64` and `stick 32` turns them into planks and sticks.
A miner (pickaxe, mine zone) brings cobblestone and raw iron; a smelter with order
`iron_ingot 16` smelts the iron using charcoal or planks as fuel.

## Part F: Blueprints and builders (Phase 6)

Save any building as a blueprint, then have builder workers put up copies of it.

### Save a blueprint

1. Build (or find) the building. Mark two opposite corners with `/settle pos1` and
   `/settle pos2` (or the wand). Start at the **floor**, not the ground under it, and include
   the roof.
2. Face the building's front door and type `/settle blueprint save house`.
   Blocks workers can't collect without silk touch or shears are fixed up for you: grass
   blocks, podzol, mycelium, paths and farmland become dirt, ores become cobblestone, and
   loose plants (short grass, ferns, vines, snow layers), leaves,
   cobwebs, ice, coral and sculk are left out. Older blueprints get the same treatment when loaded.
3. `/settle blueprint list` shows your blueprints; `/settle blueprint info house` lists the
   materials one copy needs.

### Place a construction site

Stand inside a settlement, look at the ground where the new building should go, and face
the way you want its front to face, then type `/settle build house`. A green outline shows
where it goes for 10 seconds. It's built on top of the block you look at, centered on it.

### Builders (brick)

Give a worker a **brick** (sneak + right-click). It needs to be in the settlement, and the
materials need to be in the settlement's storage.

It builds one layer at a time from the bottom: it fetches what the layer needs, clears grass
and anything else in the way (the drops go to storage), and places blocks within reach,
standing outside the building where it can. Doors, beds, stairs and torches come out facing
the right way after turning.

- `/settle sites` shows each site's progress and what's missing from storage.
- `/settle site order 1` turns site #1's missing materials into orders, so crafters and
  smelters make them (planks, glass, and so on). Those orders are removed when the site is done.
- `/settle site cancel 1` stops a site. What's built stays.
- If you break part of an unfinished building, the builder puts it back; it works from
  what's actually in the world.

## Part G: Functional buildings (Phase 7)

A building is a box you mark inside your settlement and give a type. What's inside
the box (beds, chests, tables, furnaces, a bell) decides what workers do there.

1. Mark two opposite corners of the building with the wand (left and right click),
   or with `/worker pos1` and `/worker pos2`. Include the floor and the roof.
2. `/settle building add <name> <type>`. Types:
   - `house`: workers without a bed move into its free beds and sleep there.
   - `warehouse`: its chests become the delivery chests for every worker that has
     no chest set. Full chests are skipped.
   - `workshop`: crafters and smelters without their own workstation use its
     crafting tables and furnaces (smelters share the furnaces).
   - `lumberyard` or `farm`: link it to a zone with
     `/settle building link <name> <zone>`. Gatherers in that zone drop off in
     its chests, and couriers carry the goods to the warehouse.
   - `townhall`: idle workers with no workstation gather near its bell.
3. `/settle buildings` lists them with what's inside. `/settle info` also shows
   housing (beds, workers, and how many have no bed).
4. Other commands: `/settle building remove <name>`, `/settle building type <name> <type>`.
5. Builders can register a building for you: `/settle build <blueprint> <type>`
   registers it when the build finishes.

## Part H: Manager bot interface (Phase 4)

This is for CraftBot (or any op player or the console). Players keep using the normal commands.

- `/settle manager <settlement> <player|none>`: that player gets a chat line
  `SETTLE_EVENT {json}` when a worker in the settlement has a problem, or finishes a site,
  registers a building or moves into a house. The same problem goes out at most every 5 minutes.
- `/settle api ...` (operators only). Each reply is one chat line `SETTLE_API {json}` with
  `"ok": true` or `"ok": false, "error": "..."`. Long replies come as several lines
  `SETTLE_API_PART i/n <id or -> <chunk>`; join the chunks in order. End any command with
  `id=<n>` to get `"id": "<n>"` back.
  - `status <settlement>`: center, radius, bell, zones, storage, buildings (beds, chests,
    tables, furnaces, bell), workers (state, jobs, hand, items, wants, zones, chests, home,
    position), housing, orders (have/want), sites (missing materials), stock, and every
    container with its items.
  - `events <settlement> [afterSeq]`: the last 500 worker reports. Pass the last `seq` you saw.
  - `blueprints`: names, sizes and materials.
  - `zone <s> <name> <forest|farm|mine|dig> x1 y1 z1 x2 y2 z2`, `unzone <s> <name>`
  - `building <s> add <name> <type> x1 y1 z1 x2 y2 z2 [zone]`, `building <s> remove|type|link ...`
  - `build <s> <blueprint> x y z <n|e|s|w> [type]`: x y z is the ground block under the
    middle; the facing is the way a player placing it would look.
  - `site <s> cancel <id>`, `order <s> <item> <amount>`, `storage <s> add <name> x y z | remove <name>`
  - `worker <name> assign|unassign <zone> | start | stop | chest|pickup <storage|x y z|none>
    | home|workstation <x y z|none> | join <settlement> | equip` (equip gives the item in the
    sender's hand; stand within 6 blocks).

Quick check: as op, type `/settle api status <your settlement>` and `/settle manager <your settlement> <your name>`,
then order something nobody can make (`/settle order diamond_pickaxe 1`): a `SETTLE_EVENT` line appears. Cancel it with `/settle order diamond_pickaxe 0`.

## Phase 7 checks
- [ ] Build a small house with 2 beds, register it as `house`: 2 workers with no bed report "moved in" and sleep there at night.
- [ ] Register a warehouse with a chest and remove a worker's chest: it delivers to the warehouse.
- [ ] Register a workshop with a crafting table and a furnace. Order `oak_planks 16` and `iron_ingot 4` (put raw iron and coal in storage): the crafter and smelter work there.
- [ ] Register a lumberyard with a chest, link it to the forest zone: the lumberjack drops logs there, and a courier (chest item, no pickup set) carries them to the warehouse.
- [ ] Register a town hall with a bell: idle workers walk over to it.
- [ ] `/settle build hut house`: when it's finished, `/settle buildings` lists it as a house.

## Phase 6 checks

- [ ] Save a small building as a blueprint; `/settle blueprint info` lists its materials
- [ ] `/settle build` shows the outline; a builder with materials in storage builds it
- [ ] Turned to face a different way, doors and stairs still face the right way
- [ ] Missing materials show up in `/settle sites`; `/settle site order` makes a crafter produce planks
- [ ] The builder walks out of the finished building and delivers leftovers

## Phase 5 checks

- [ ] `/settle order oak_planks 32` then `/settle orders` shows `0 / 32`
- [ ] A crafter with oak logs in storage makes planks until storage has 32, then stops
- [ ] Order `wooden_pickaxe 1` with only logs in storage: it makes planks, sticks, then the pickaxe
- [ ] A smelter with raw iron in its pickup chest and coal in storage fills the furnace and delivers iron ingots
- [ ] Break a worker's axe (or let it wear out) with a spare axe in storage: it fetches the spare
- [ ] A farmer with no seeds left fetches seeds from storage

## Wand checks

- [ ] `/settle wand` gives the wand; left- and right-clicking blocks shows the green outline
- [ ] Right-clicking a new villager hires it; sneak + right-click opens its menu
- [ ] Main menu > Make a zone: pick a type, type a name, and it shows up in the worker's Zones screen
- [ ] Right-click a chest: set it as the delivery chest; register another as storage with a typed name
- [ ] Right-click a bed sets the home; Workstation button + right-click a block sets the workstation
- [ ] Start/Stop and Fire work from the menu

## Phase 3 checks

- [ ] `/settle create` makes a settlement and `/settle info` shows it
- [ ] Two zones of different types (a forest and a farm): one worker with an axe and a hoe chops only in
      the forest zone and farms only in the farm zone
- [ ] Two workers deliver to the same named storage, and `/settle stock` adds up what they brought
- [ ] With a home bed, a worker goes to bed at night (or after `/time set night`) and back to work at `/time set day`
- [ ] With a workstation, an idle worker waits next to it
- [ ] After a restart, `/settle info` still shows zones, storage and workers

## Phase 2 checks

- [ ] A villager with only a hoe harvests ripe crops and delivers them; with seeds it also replants
- [ ] With seeds near water, it tills dirt into farmland and plants it
- [ ] A pickaxe worker clears the marked box layer by layer and never digs outside it, never next to water or lava
- [ ] A villager with an axe and a hoe switches between the two jobs by itself
- [ ] Taking a tool back (sneak + right-click, empty hand) stops that job only
- [ ] A courier moves everything from its pickup chest to its delivery chest, and keeps its own chest item
- [ ] Workers refuse other items (dirt, food, etc.)
- [ ] After a server restart, workers keep their items and jobs

## Phase 1 checks (lumberjack)

- [x] It walks to a tree, chops every log, and the tree's wood ends up in the chest (confirmed Dec 13)

---

## Known limits (guesses to confirm in testing)

- **Movement.** Workers walk with Minecraft's own pathfinder. The villager's normal brain
  sometimes wants to wander, so the plugin keeps re-sending the destination. If a worker
  stands still for 4 seconds, it hops up to 3 blocks toward its goal (`allow-nudge` in config.yml).
  After 4 hops it skips that target and tells you.
- **Felling.** Lumberjacks cut every connected log while standing at the bottom of the tree.
- **Mining pits.** Villagers can only step up 1 block. In a deep pit they rely on the hop above, which is
  why the default depth is 6 layers.
- **Sleeping.** Workers only rest if they have a home bed. Without one they keep working at night.
- **Villagers with a job** (librarian, farmer, ...) may briefly swap the tool for a trade item
  when a player stands nearby. The plugin puts the tool back. Unemployed villagers avoid this.
- Workers only run while a player is nearby (the chunk is loaded).

---

## Building from source (only if you change the code)

```powershell
cd C:\path\to\CraftBots\settlements
.\gradlew.bat build
```

The new jar is `build\libs\settlements-0.8.1.jar`. The first build downloads Gradle and the
Paper API, so it takes a few minutes.
