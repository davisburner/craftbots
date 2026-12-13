// CraftBots: deterministic "get me X from scratch" planner and recovery helpers.
// The small local model is bad at multi-step crafting chains, so this code does the whole chain:
// gather logs -> planks -> sticks -> crafting table -> tool, mine stone/ore when needed, smelt ingots.
import * as mc from '../../utils/mcdata.js';
import * as world from './world.js';
import * as skills from './skills.js';

export const log = (bot, msg) => skills.log(bot, msg);
const MAX_DEPTH = 10;
const SEARCH_RANGE = 64;
const TIER_ORDER = ['wooden', 'stone', 'iron', 'golden', 'diamond', 'netherite'];
// items that should be mined or smelted rather than crafted (they also have "uncraft from block" recipes)
const PREFER_GATHER = /(_log|_stem)$|^(cobblestone|cobbled_deepslate|coal|diamond|emerald|redstone|lapis_lazuli|flint|clay_ball|sand|gravel|dirt)$|^raw_/;
const PREFER_SMELT = /^(iron_ingot|gold_ingot|copper_ingot|glass|charcoal|stone|smooth_stone)$/;

const isTreeBlock = name => /(_log|_leaves|_stem|_wood)$/.test(name || '') || name === 'vine';

// Indirection so the planner can be tested without a live server.
export const ops = {
    collectBlock: (bot, name, n) => skills.collectBlock(bot, name, n),
    craftRecipe: (bot, name, n) => skills.craftRecipe(bot, name, n),
    smeltItem: (bot, name, n) => skills.smeltItem(bot, name, n),
    nearestBlock: (bot, name, range) => world.getNearestBlock(bot, name, range),
};

function inventoryCounts(bot) {
    const counts = {};
    for (const item of bot.inventory.items()) counts[item.name] = (counts[item.name] || 0) + item.count;
    return counts;
}
function invCount(bot, name) {
    return inventoryCounts(bot)[name] || 0;
}
const itemId = name => registry.itemsByName[name]?.id;
const itemName = id => registry.items[id]?.name || null;
function blockSourcesFor(name) {
    const id = itemId(name);
    return registry.blocksArray.filter(b => b.drops && b.drops.some(d => (typeof d === 'object' ? d.drop?.id ?? d.id : d) === id)).map(b => b.name);
}

// ---- recipe helpers ----
let registry = null; // set from the bot on first use (same data as minecraft-data)
function recipeVariants(name) {
    const id = itemId(name);
    const raw = id !== undefined ? (registry.recipes[id] || []) : [];
    return raw.map(r => {
        const ingredients = {};
        const cells = r.ingredients ? r.ingredients : (r.inShape ? r.inShape.flat() : []);
        for (const cell of cells) {
            const ingId = cell && typeof cell === 'object' ? cell.id : cell;
            if (ingId === null || ingId === undefined || ingId < 0) continue;
            const ingName = itemName(ingId);
            if (!ingName) continue;
            ingredients[ingName] = (ingredients[ingName] || 0) + 1;
        }
        const needsTable = !!(r.inShape && (r.inShape.length > 2 || r.inShape.some(row => row.length > 2)))
            || (r.ingredients && r.ingredients.length > 4);
        return { ingredients, out: r.result.count || 1, needsTable };
    }).filter(v => Object.keys(v.ingredients).length > 0);
}

function blockSourcesNearby(bot, name, cache) {
    const key = `src:${name}`;
    if (cache.has(key)) return cache.get(key);
    let sources = registry.blocksByName[name] ? [name, ...blockSourcesFor(name)] : blockSourcesFor(name);
    if (name === 'cobblestone') sources = ['stone', 'cobblestone', ...sources];
    const found = [];
    for (const blockName of new Set(sources)) {
        if (/crafting_table|furnace|chest|barrel|_block$|_planks$|_slab|_stairs|bookshelf/.test(blockName) && blockName !== name) continue; // never break player stuff
        const block = ops.nearestBlock(bot, blockName, SEARCH_RANGE);
        if (block) found.push({ blockName, distance: bot.entity.position.distanceTo(block.position) });
    }
    found.sort((a, b) => a.distance - b.distance);
    cache.set(key, found);
    return found;
}

function bestHarvestTool(bot, blockName) {
    const block = bot.registry.blocksByName[blockName];
    if (!block || !block.harvestTools) return { ok: true };
    const toolNames = Object.keys(block.harvestTools).map(id => itemName(Number(id))).filter(Boolean);
    if (toolNames.some(t => invCount(bot, t) > 0)) return { ok: true };
    toolNames.sort((a, b) => TIER_ORDER.indexOf(a.split('_')[0]) - TIER_ORDER.indexOf(b.split('_')[0]));
    return { ok: false, tool: toolNames[0] };
}

// Rough cost estimate used to pick between recipe variants (e.g. oak vs. birch planks).
// `path` holds the items already being made higher up, so loops like coal -> coal_block -> coal are skipped.
function estimate(bot, name, count, depth, cache, inv, path) {
    const have = inv[name] || 0;
    if (have >= count) return 0;
    if (path.has(name)) return Infinity;
    const need = count - have;
    if (depth > 5) return 50 * need;
    const key = `est:${name}:${need}`;
    if (cache.has(key)) return cache.get(key);
    const sub = new Set(path).add(name);
    let best = Infinity;
    if (PREFER_GATHER.test(name) || !recipeVariants(name).length) {
        const src = blockSourcesNearby(bot, name, cache.sources);
        if (src.length) {
            best = need * 2 + src[0].distance / 16;
            const tool = bestHarvestTool(bot, src[0].blockName);
            if (!tool.ok) best += estimate(bot, tool.tool, 1, depth + 1, cache, inv, sub);
        }
    }
    if (PREFER_SMELT.test(name)) {
        const ing = smeltIngredient(name);
        if (ing) best = Math.min(best, 3 + estimate(bot, ing, need, depth + 1, cache, inv, sub));
    }
    if (best === Infinity) {
        for (const v of recipeVariants(name)) {
            const times = Math.ceil(need / v.out);
            let cost = 1;
            for (const [ing, n] of Object.entries(v.ingredients)) cost += estimate(bot, ing, n * times, depth + 1, cache, inv, sub);
            best = Math.min(best, cost);
        }
    }
    cache.set(key, best);
    return best;
}

let lastBot = null;
function anyLogName() {
    // for charcoal: use a log we carry, else the nearest kind of tree
    const carried = lastBot && lastBot.inventory.items().find(i => /_log$/.test(i.name));
    if (carried) return carried.name;
    const nearest = lastBot && registry.blocksArray.filter(b => /_log$/.test(b.name) && !b.name.startsWith('stripped'))
        .map(b => ({ name: b.name, block: ops.nearestBlock(lastBot, b.name, SEARCH_RANGE) })).find(x => x.block);
    return nearest ? nearest.name : 'oak_log';
}
const smeltIngredient = name => mc.getItemSmeltingIngredient(name)
    || (name === 'charcoal' ? anyLogName() : null)
    || { stone: 'cobblestone', smooth_stone: 'stone' }[name] || null;

function pickVariant(bot, name, need, sourceCache, path) {
    const inv = inventoryCounts(bot);
    const cache = new Map(); cache.sources = sourceCache; // fresh estimates for the current inventory
    const sub = new Set(path).add(name);
    return recipeVariants(name).map(v => {
        const times = Math.ceil(need / v.out);
        let cost = 0;
        for (const [ing, n] of Object.entries(v.ingredients)) cost += estimate(bot, ing, n * times, 1, cache, inv, sub);
        return { v, times, cost };
    }).filter(x => x.cost < Infinity).sort((a, b) => a.cost - b.cost)[0] || null;
}

// ---- main planner ----
export async function obtainItem(bot, name, count = 1, depth = 0, cache = new Map(), path = new Set()) {
    registry = bot.registry;
    lastBot = bot;
    if (bot.interrupt_code) return false;
    const have = invCount(bot, name);
    if (have >= count) return true;
    const need = count - have;
    if (itemId(name) === undefined) { log(bot, `"${name}" is not a Minecraft item id.`); return false; }
    if (depth > MAX_DEPTH || path.has(name)) return false;
    const sub = new Set(path).add(name);

    // 1. gather from the world (logs, cobblestone, ores...)
    if (PREFER_GATHER.test(name) || (!recipeVariants(name).length && !PREFER_SMELT.test(name))) {
        if (await gather(bot, name, count, depth, cache, sub)) return true;
        if (bot.interrupt_code) return false;
    }

    // 2. smelt (ingots, stone, glass...)
    if (PREFER_SMELT.test(name)) {
        const ing = smeltIngredient(name);
        if (ing && await smelt(bot, name, ing, need, depth, cache, sub) && invCount(bot, name) >= count) return true;
        if (bot.interrupt_code) return false;
    }

    // 3. craft: pick the cheapest recipe variant, get every ingredient, then craft
    const choice = pickVariant(bot, name, need, cache, path);
    if (!choice) {
        if (!recipeVariants(name).length) log(bot, `I can't find any ${name} nearby.`);
        else log(bot, `I can't find the materials for ${name} nearby.`);
        return false;
    }
    const { v, times } = choice;
    // getting one ingredient can use up another (sticks eat planks), so loop until all are present at once
    for (let pass = 0; pass < 4; pass++) {
        const missing = Object.entries(v.ingredients).filter(([ing, n]) => invCount(bot, ing) < n * times);
        if (!missing.length) break;
        for (const [ing, n] of missing) {
            const target = n * times + (pass > 0 ? 0 : 0);
            if (!await obtainItem(bot, ing, target, depth + 1, cache, sub)) {
                log(bot, `Couldn't get ${target} ${ing} for ${name}.`);
                return false;
            }
        }
    }
    if (v.needsTable && !ops.nearestBlock(bot, 'crafting_table', 16) && invCount(bot, 'crafting_table') === 0) {
        if (!await obtainItem(bot, 'crafting_table', 1, depth + 1, cache, sub)) return false;
        // the table cost planks; top the ingredients back up
        for (const [ing, n] of Object.entries(v.ingredients)) {
            if (invCount(bot, ing) < n * times && !await obtainItem(bot, ing, n * times, depth + 1, cache, sub)) return false;
        }
    }
    await ops.craftRecipe(bot, name, times);
    return invCount(bot, name) >= count;
}

async function gather(bot, name, count, depth, cache, path) {
    for (let attempt = 0; attempt < 3 && invCount(bot, name) < count; attempt++) {
        cache.delete(`src:${name}`);
        const sources = blockSourcesNearby(bot, name, cache);
        if (!sources.length) { log(bot, `No ${name} source within ${SEARCH_RANGE} blocks.`); return false; }
        const { blockName } = sources[0];
        const tool = bestHarvestTool(bot, blockName);
        if (!tool.ok) {
            log(bot, `Need a ${tool.tool} to mine ${blockName}.`);
            if (!await obtainItem(bot, tool.tool, 1, depth + 1, cache, path)) return false;
        }
        const missing = count - invCount(bot, name);
        await ops.collectBlock(bot, blockName, missing);
        if (isTreeBlock(blockName)) await getOffTree(bot);
        if (bot.interrupt_code) return false;
    }
    return invCount(bot, name) >= count;
}

async function smelt(bot, name, ingredient, need, depth, cache, path) {
    if (!await obtainItem(bot, ingredient, need, depth + 1, cache, path)) return false;
    if (!ops.nearestBlock(bot, 'furnace', 16) && invCount(bot, 'furnace') === 0) {
        if (!await obtainItem(bot, 'furnace', 1, depth + 1, cache, path)) return false;
    }
    const fuel = mc.getSmeltingFuel(bot);
    const fuelNeeded = fuel ? Math.ceil(need / mc.getFuelSmeltOutput(fuel.name)) : 0;
    // don't burn the logs we are about to turn into charcoal
    const fuelIsInput = fuel && fuel.name === ingredient && invCount(bot, ingredient) < need + fuelNeeded;
    if (fuel && !fuelIsInput && invCount(bot, fuel.name) < fuelNeeded) {
        await obtainItem(bot, fuel.name, fuelNeeded, depth + 1, cache, path);
    }
    if (!fuel || fuelIsInput || invCount(bot, fuel.name) < fuelNeeded) {
        const coal = Math.ceil(need / 8);
        let fuelOk = false;
        if (blockSourcesNearby(bot, 'coal', cache).length) fuelOk = await obtainItem(bot, 'coal', coal, depth + 1, cache, path);
        if (!fuelOk) {
            const choice = pickVariant(bot, 'crafting_table', 1, cache, path); // reuse: finds which planks we can make
            const planks = choice ? Object.keys(choice.v.ingredients)[0] : 'oak_planks';
            fuelOk = await obtainItem(bot, planks, Math.ceil(need / 1.5), depth + 1, cache, path);
        }
        if (!fuelOk) { log(bot, 'No fuel for the furnace.'); return false; }
    }
    return ops.smeltItem(bot, ingredient, need);
}

// ---- recovery ----
// Climb down off a tree by breaking the log/leaf blocks underneath, one at a time (no fall damage).
export async function getOffTree(bot) {
    let steps = 0;
    for (; steps < 40; steps++) {
        if (bot.interrupt_code) break;
        const pos = bot.entity.position.floored();
        const below = bot.blockAt(pos.offset(0, -1, 0));
        if (!below) break;
        if (below.name === 'air' || below.name === 'cave_air') { if (bot.entity.onGround) break; await bot.waitForTicks(5); continue; }
        if (!isTreeBlock(below.name)) break;
        // only bother if we are actually up in the tree (not just standing next to a stump on the ground)
        const twoBelow = bot.blockAt(pos.offset(0, -2, 0));
        if (twoBelow && !isTreeBlock(twoBelow.name) && twoBelow.boundingBox === 'block' && !below.name.endsWith('_leaves')) break;
        try {
            await bot.tool.equipForBlock(below);
            await bot.dig(below);
        } catch (err) { break; }
        await bot.waitForTicks(8);
    }
    if (steps > 0) log(bot, `Climbed down from the tree (${steps} blocks).`);
    return steps > 0;
}

export async function unstuck(bot) {
    const start = bot.entity.position.clone();
    bot.pathfinder.stop();
    bot.clearControlStates();
    await getOffTree(bot);
    // underground or boxed in: head for the surface
    const head = bot.blockAt(bot.entity.position.floored().offset(0, 2, 0));
    if (head && head.boundingBox === 'block' && !isTreeBlock(head.name)) await skills.goToSurface(bot);
    await skills.moveAway(bot, 4);
    const moved = bot.entity.position.distanceTo(start);
    const p = bot.entity.position;
    log(bot, `Unstuck: moved ${moved.toFixed(1)} blocks, now at ${Math.floor(p.x)}, ${Math.floor(p.y)}, ${Math.floor(p.z)}.`);
}
