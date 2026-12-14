// CraftBots: general "get me anything" command plus recovery.
// The model only says WHAT it wants; obtainItem works out the recipe tree from game data,
// checks the inventory, then gathers, smelts and crafts in dependency order.
import * as cb from '../library/craftbot_skills.js';
import { buildStructure, KNOWN_HOUSES } from '../library/craftbot_structures.js';
import * as settle from '../library/craftbot_settlement.js';
import * as explore from '../library/craftbot_explore.js';
import * as seen from '../library/craftbot_seen.js';
import * as manager from '../library/craftbot_manager.js';

function asAction(label, fn, timeoutMins = 20, resume = false) {
    return async function (agent, ...args) {
        const result = await agent.actions.runAction(`action:${label}`, async () => {
            await fn(agent, ...args);
        }, { timeout: timeoutMins, resume });
        if (result.interrupted && !result.timedout) return;
        return result.message;
    };
}

const TOOL_SETS = {
    wooden: ['wooden_pickaxe', 'wooden_axe', 'wooden_sword', 'wooden_shovel'],
    stone: ['stone_pickaxe', 'stone_axe', 'stone_sword', 'stone_shovel'],
    iron: ['iron_pickaxe', 'iron_axe', 'iron_sword', 'iron_shovel'],
    diamond: ['diamond_pickaxe', 'diamond_axe', 'diamond_sword', 'diamond_shovel']
};

export const toolActions = [
    {
        name: '!obtainItem',
        description: 'Get any item from scratch. Works out the full recipe chain automatically: gathers logs, crafts planks and sticks, places a crafting table, mines stone or ore with the right pickaxe, smelts ingots, then crafts the item. If none is nearby it prepares (sword, torches, food) and goes exploring: digging down to the right depth for ores, or walking further for trees. It also takes ingredients from nearby chests first. Use this whenever asked to make, craft or get something, e.g. !obtainItem("wooden_axe", 1) or !obtainItem("torch", 16).',
        params: {
            'item_name': { type: 'string', description: 'The item to get, e.g. stone_pickaxe, oak_planks (or just planks), chest, iron_ingot.' },
            'num': { type: 'int', description: 'How many to have in total.', domain: [1, Number.MAX_SAFE_INTEGER] }
        },
        perform: asAction('obtainItem', async (agent, item_name, num) => {
            const bot = agent.bot;
            const { ok, item } = await cb.obtainFlexible(bot, item_name, num);
            const have = bot.inventory.items().filter(i => i.name === item).reduce((n, i) => n + i.count, 0);
            cb.log(bot, ok ? `Done: I have ${have} ${item}.` : `Could not finish ${item_name}; I have ${have} ${item}.`);
            if (bot._cbExplored) { bot._cbExplored = false; await cb.goHome(bot, 'trip finished'); }
        })
    },
    {
        name: '!makeTools',
        description: 'Make a full set of tools (pickaxe, axe, sword, shovel) of a material, gathering everything needed. Material is "wooden", "stone", "iron" or "diamond".',
        params: {
            'material': { type: 'string', description: 'wooden, stone, iron or diamond' }
        },
        perform: asAction('makeTools', async (agent, material) => {
            const bot = agent.bot;
            const set = TOOL_SETS[String(material).toLowerCase().replace(/^wood$/, 'wooden')];
            if (!set) { cb.log(bot, `Unknown material "${material}". Use wooden, stone, iron or diamond.`); return; }
            const made = [];
            for (const tool of set) {
                if (bot.interrupt_code) return;
                if (await cb.obtainItem(bot, tool, 1)) made.push(tool);
                else { cb.log(bot, `Stopped at ${tool}.`); break; }
            }
            cb.log(bot, made.length ? `Tools ready: ${made.join(', ')}.` : 'Could not make any tools.');
            if (bot._cbExplored) { bot._cbExplored = false; await cb.goHome(bot, 'trip finished'); }
        }, 30)
    },
    {
        name: '!putInFurnace',
        description: 'Put an item into the nearest furnace (places one if needed). Fuel like coal, charcoal or planks goes in the fuel slot; anything else (raw_iron, logs, sand, food) goes in the smelting slot. Takes the item from nearby chests if needed. Use !clearFurnace to take results out.',
        params: {
            'item_name': { type: 'ItemName', description: 'The item to put in, e.g. coal or raw_iron.' },
            'num': { type: 'int', description: 'How many.', domain: [1, Number.MAX_SAFE_INTEGER] }
        },
        perform: asAction('putInFurnace', async (agent, item_name, num) => {
            await cb.putInFurnace(agent.bot, item_name, num);
        }, 5)
    },
    {
        name: '!prepareForTrip',
        description: 'Get ready to go mining or exploring: make or grab a sword, take armor and food from nearby chests, and make torches.',
        params: {},
        perform: asAction('prepareForTrip', async (agent) => {
            await cb.prepareForTrip(agent.bot);
        }, 10)
    },
    {
        name: '!setHome',
        description: 'Save where you are standing as home. You return here after trips and at night. Remembered after restarts.',
        params: {},
        perform: async function (agent) {
            const h = cb.setHome(agent.bot);
            return `Home set at ${h.x}, ${h.y}, ${h.z}.`;
        }
    },
    {
        name: '!goHome',
        description: 'Go back to the saved home spot.',
        params: {},
        perform: asAction('goHome', async (agent) => {
            await cb.goHome(agent.bot);
        }, 5)
    },
    {
        name: '!buildHouse',
        description: 'Build a vanilla plains village house a few blocks in front of you. Gathers and crafts every material first (wood, cobblestone, glass, wool for the bed...), clears the spot, then builds it. Types: ' + Object.keys(KNOWN_HOUSES).join(', ') + '.',
        params: {
            'house_type': { type: 'string', description: 'small_house (default), small_house_2, small_house_3, small_house_4, medium_house or big_house' }
        },
        perform: asAction('buildHouse', async (agent, house_type) => {
            const type = KNOWN_HOUSES[house_type] ? house_type : 'small_house';
            await buildStructure(agent.bot, type);
            if (agent.bot._cbExplored) agent.bot._cbExplored = false; // stay at the new house
        }, 90)
    },
    {
        name: '!settlementStatus',
        description: 'Check a Settlements village: its workers and what they are doing, unfinished orders, and who needs a tool. Use "" for the nearest settlement.',
        params: { 'settlement': { type: 'string', description: 'Settlement name, or "" for the nearest one.' } },
        perform: async (agent, settlement) => {
            const found = await settle.resolveSettlement(agent.bot, settlement);
            if (!found) return 'There are no settlements on this server yet.';
            return settle.describeSettlement(await settle.readSettlement(agent.bot, found.name));
        }
    },
    {
        name: '!helpSettlement',
        description: 'Help the villagers of a settlement: gathers or crafts whatever its unfinished orders still need and delivers it to the settlement storage, and keeps a spare axe, pickaxe, hoe and shovel there so workers can replace broken tools. Use "" for the nearest settlement.',
        params: { 'settlement': { type: 'string', description: 'Settlement name, or "" for the nearest one.' } },
        perform: asAction('helpSettlement', async (agent, settlement) => {
            await settle.helpSettlement(agent.bot, settlement);
        }, 60)
    },
    {
        name: '!settlementOrder',
        description: 'Tell a settlement to keep an amount of an item in storage (its crafters and smelters then make it). Amount 0 cancels the order. Use "" for the nearest settlement.',
        params: {
            'settlement': { type: 'string', description: 'Settlement name, or "" for the nearest one.' },
            'item_name': { type: 'ItemName', description: 'The item, like oak_planks or iron_ingot.' },
            'amount': { type: 'int', description: 'How many to keep in storage (0 cancels).', domain: [0, 100000] }
        },
        perform: async (agent, settlement, item_name, amount) => {
            return await settle.placeOrder(agent.bot, settlement, item_name, amount);
        }
    },
    {
        name: '!giveWorker',
        description: 'Give a settlement worker (villager) an item, like sneak + right-clicking it: a tool unlocks or restocks its job (axe = lumberjack, hoe = farmer, pickaxe = miner, shovel = digger), a chest = courier, crafting_table = crafter, furnace = smelter, brick = builder. Makes the item first if needed.',
        params: {
            'worker_name': { type: 'string', description: 'The worker\'s name, shown above its head (e.g. Lumberjack1).' },
            'item_name': { type: 'ItemName', description: 'The item to give, e.g. stone_axe, iron_hoe, chest, crafting_table, furnace, brick.' }
        },
        perform: asAction('giveWorker', async (agent, worker_name, item_name) => {
            await settle.giveWorker(agent.bot, worker_name, item_name);
        }, 20)
    },
    {
        name: '!manageSettlement',
        description: 'Start (true) or stop (false) managing a settlement: you get its problem reports, fix zones, delivery chests and beds, hand workers tools, bring materials for orders and building sites, and tell the player about anything you can\'t fix. Keeps going after restarts. Use "" for the nearest settlement.',
        params: {
            'settlement': { type: 'string', description: 'Settlement name, or "" for the nearest one.' },
            'on': { type: 'boolean', description: 'true to start managing, false to stop.' }
        },
        perform: async (agent, settlement, on) => {
            if (!on) return await manager.stopManaging(agent.bot);
            return await manager.startManaging(agent.bot, settlement, agent.last_sender);
        }
    },
    {
        name: '!managerReport',
        description: 'Report on the settlement you manage: what each worker is doing, orders, building sites, beds and tools wanted.',
        params: {},
        perform: async (agent) => await manager.managerReport(agent.bot)
    },
    {
        name: '!settlementBuild',
        description: 'Place a construction site for a saved blueprint just in front of you, facing the way you look. The settlement\'s builder (a worker with a brick) builds it. building_type registers it when done: house, warehouse, workshop, lumberyard, farm, townhall, or "" for none.',
        params: {
            'blueprint': { type: 'string', description: 'Blueprint name (saved with /settle blueprint save).' },
            'building_type': { type: 'string', description: 'house, warehouse, workshop, lumberyard, farm, townhall, or "".' }
        },
        perform: async (agent, blueprint, building_type) => await manager.placeBuildSite(agent.bot, blueprint, String(building_type || '').trim())
    },
    {
        name: '!settlementZone',
        description: 'Mark a work zone for settlement workers, centred where you stand: forest (lumberjacks), farm (farmers), mine (miners dig down a few layers) or dig (diggers).',
        params: {
            'name': { type: 'string', description: 'Zone name, e.g. "northwoods".' },
            'type': { type: 'string', description: 'forest, farm, mine or dig.' },
            'size': { type: 'int', description: 'Width in blocks (5 to 97).', domain: [5, 97] }
        },
        perform: async (agent, name, type, size) => {
            const t = String(type).toLowerCase().trim();
            if (!['forest', 'farm', 'mine', 'dig'].includes(t)) return 'Zone type must be forest, farm, mine or dig.';
            return await manager.markZone(agent.bot, String(name).trim().replace(/\s+/g, '_'), t, size);
        }
    },
    {
        name: '!findStructure',
        description: 'Explore on foot to find a structure or biome, recognizing it by its blocks: village, desert_temple, jungle_temple, witch_hut, igloo, pillager_outpost, ocean_monument, woodland_mansion, mineshaft, ruined_portal, ancient_city, trial_chambers, trail_ruins, or a biome like desert, plains, cherry_grove. Goes to places it has seen before first, and heads for the right biomes. Saves what it finds.',
        params: { 'place': { type: 'string', description: 'What to find, e.g. "village", "desert_temple" or "cherry_grove".' } },
        perform: asAction('findStructure', async (agent, place) => {
            await seen.findStructure(agent.bot, place);
        }, 60, true)
    },
    {
        name: '!whereSeen',
        description: 'Answer "where did you see X?": the nearest places you remember seeing a block, ore, tree, animal, structure or biome, with distance and direction. Looks only in memory, no walking.',
        params: { 'thing': { type: 'string', description: 'What to look up, e.g. "sheep", "iron", "sugar cane", "village", "desert".' } },
        perform: async (agent, thing) => {
            seen.lookAround(agent.bot);
            return seen.describeSightings(agent.bot, thing);
        }
    },
    {
        name: '!whatSeen',
        description: 'List the kinds of things you remember seeing (structures, biomes, animals, resources).',
        params: {},
        perform: async (agent) => seen.summary(agent.bot)
    },
    {
        name: '!scout',
        description: 'Look for a block without mining it (an ore, sand, clay, any "log"...). Checks places it saw it before, searches nearby, then explores, then reports where it is and saves the spot. To collect it instead, use !obtainItem.',
        params: { 'block_name': { type: 'string', description: 'Block to look for, e.g. "diamond_ore", "sand", "log".' } },
        perform: asAction('scout', async (agent, block_name) => {
            await explore.scoutBlock(agent.bot, String(block_name).toLowerCase().trim().replace(/\s+/g, '_'));
        }, 30)
    },
    {
        name: '!markPlace',
        description: 'Save where you are standing under a name (kept after restarts), e.g. "mine", "farm", "nice_view".',
        params: { 'name': { type: 'string', description: 'Name for this spot.' } },
        perform: async (agent, name) => {
            const key = cb.savePlace(agent.bot, name, agent.bot.entity.position, 'marked');
            const p = agent.bot.entity.position;
            return `Saved "${key}" at ${Math.floor(p.x)}, ${Math.floor(p.y)}, ${Math.floor(p.z)}.`;
        }
    },
    {
        name: '!goToPlace',
        description: 'Travel to a saved place (home, a found village or temple, a scouted ore, or a marked spot), even far away.',
        params: { 'name': { type: 'string', description: 'Saved place name, e.g. "home", "village", "desert_temple".' } },
        perform: asAction('goToPlace', async (agent, name) => {
            await explore.goToPlace(agent.bot, name);
        }, 60, true)
    },
    {
        name: '!listPlaces',
        description: 'List every place you have saved.',
        params: {},
        perform: async (agent) => `Places I know: ${explore.placeNames(agent.bot)}.`
    },
    {
        name: '!fillMap',
        description: 'Make a map (or use the one you started), hold it and walk the whole area it covers so it fills in, then give it to the player who asked.',
        params: {},
        perform: asAction('fillMap', async (agent) => {
            await explore.fillMap(agent.bot, agent.last_sender);
        }, 60, true)
    },
    {
        name: '!unstuck',
        description: 'Get unstuck: climbs down from trees, digs out to the surface if boxed in, and moves to open ground. Use when stuck, trapped, on top of a tree, or not moving.',
        params: {},
        perform: asAction('unstuck', async (agent) => {
            await cb.unstuck(agent.bot);
        }, 3)
    }
];
