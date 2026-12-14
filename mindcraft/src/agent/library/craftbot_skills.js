// CraftBots: deterministic "get me X from scratch" planner and recovery helpers.
// The small local model is bad at multi-step crafting chains, so this code does the whole chain:
// gather logs -> planks -> sticks -> crafting table -> tool, mine stone/ore when needed, smelt ingots.
import * as mc from '../../utils/mcdata.js';
import * as world from './world.js';
import * as skills from './skills.js';
import pf from 'mineflayer-pathfinder';
import fs from 'fs';
import path from 'path';
import { createRequire } from 'module';
const require = createRequire(import.meta.url);

export const log = (bot, msg) => skills.log(bot, msg);
const MAX_DEPTH = 10;
const SEARCH_RANGE = 64;
const TIER_ORDER = ['wooden', 'stone', 'iron', 'golden', 'diamond', 'netherite'];
// items that should be mined or smelted rather than crafted (they also have "uncraft from block" recipes)
const PREFER_GATHER = /(_log|_stem)$|^(cobblestone|cobbled_deepslate|coal|diamond|emerald|redstone|lapis_lazuli|flint|clay_ball|sand|gravel|dirt)$|^raw_/;
const PREFER_SMELT = /^(iron_ingot|gold_ingot|copper_ingot|glass|charcoal|stone|smooth_stone)$/;

const TOOL_FOR = { raw_iron: 'stone_pickaxe', raw_gold: 'iron_pickaxe', diamond: 'iron_pickaxe', redstone: 'iron_pickaxe', coal: 'wooden_pickaxe', cobblestone: 'wooden_pickaxe', raw_copper: 'stone_pickaxe', lapis_lazuli: 'stone_pickaxe' };
const PICK_TIERS = ['wooden_pickaxe', 'stone_pickaxe', 'iron_pickaxe', 'diamond_pickaxe', 'netherite_pickaxe'];
const isTreeBlock = name => /(_log|_leaves|_stem|_wood)$/.test(name || '') || name === 'vine';

// Indirection so the planner can be tested without a live server.
export const ops = {
    collectBlock: (bot, name, n) => skills.collectBlock(bot, name, n),
    craftRecipe: (bot, name, n) => skills.craftRecipe(bot, name, n),
    smeltItem: (bot, name, n) => skills.smeltItem(bot, name, n),
    nearestBlock: (bot, name, range) => world.getNearestBlock(bot, name, range),
    exploreStep: (bot, name, step) => exploreStep(bot, name, step),
    // dye recipes in the game data name one colour (e.g. black_wool) for "any"; craft with white instead
    craftRecolored: async (bot, name, times, { from, to }) => {
        const Recipe = require('prismarine-recipe')(bot.registry).Recipe;
        const fromId = bot.registry.itemsByName[from].id, toId = bot.registry.itemsByName[to].id;
        const raw = (bot.registry.recipes[bot.registry.itemsByName[name].id] || [])
            .find(r => JSON.stringify(r.ingredients || r.inShape).includes(String(fromId)));
        if (!raw) { log(bot, `No dye recipe for ${name}.`); return false; }
        const swap = x => (x === fromId ? toId : (x && typeof x === 'object' && x.id === fromId ? { ...x, id: toId } : x));
        const fixed = { ...raw, ingredients: raw.ingredients?.map(swap), inShape: raw.inShape?.map(row => row.map(swap)) };
        if (!fixed.ingredients) delete fixed.ingredients;
        if (!fixed.inShape) delete fixed.inShape;
        const recipe = new Recipe(fixed);
        const table = recipe.requiresTable ? ops.nearestBlock(bot, 'crafting_table', 16) : null;
        try { await bot.craft(recipe, times, table); log(bot, `Dyed: crafted ${name}.`); return true; }
        catch (err) { log(bot, `Couldn't craft ${name}: ${err.message}`); return false; }
    },
    killMob: (bot, mob) => skills.attackEntity(bot, mob, true),
    shearMob: async (bot, mob) => {
        await goalWithTimeout(bot, new pf.goals.GoalFollow(mob, 1.5), 30);
        try {
            await bot.equip(bot.inventory.items().find(i => i.name === 'shears'), 'hand');
            await bot.activateEntity(mob);
            log(bot, 'Sheared a sheep.');
        } catch (err) { log(bot, `Couldn't shear: ${err.message}`); }
        await bot.waitForTicks(10);
        await skills.pickupNearbyItems(bot);
    },
    stripLog: async (bot, base, axes) => {
        const pos = world.getNearestFreeSpace(bot, 1, 4);
        if (!pos) { log(bot, 'No room to strip logs here.'); return false; }
        await skills.placeBlock(bot, base, pos.x, pos.y, pos.z);
        const placed = bot.blockAt(pos);
        if (!placed || placed.name !== base) return true; // try again
        try {
            await bot.equip(bot.inventory.items().find(i => axes.includes(i.name)), 'hand');
            await bot.lookAt(placed.position.offset(0.5, 0.5, 0.5));
            await bot.activateBlock(placed);
            await bot.waitForTicks(4);
        } catch (err) { log(bot, `Couldn't strip the log: ${err.message}`); }
        const after = bot.blockAt(pos);
        if (after) { await bot.dig(after); await bot.waitForTicks(6); await skills.pickupNearbyItems(bot); }
        return true;
    },
    nearbyContainers: (bot) => world.getNearestBlocks(bot, ['chest', 'trapped_chest', 'barrel'], 16, 12),
    openContainer: async (bot, block) => {
        const p = block.position;
        await skills.goToPosition(bot, p.x, p.y, p.z, 2);
        return bot.openContainer(bot.blockAt(p));
    },
};

// ---- use what's already in nearby chests before gathering ----
async function scanContainers(bot, cache) {
    if (cache.has('containers')) return cache.get('containers');
    const found = [];
    for (const block of ops.nearbyContainers(bot) || []) {
        if (bot.interrupt_code) break;
        if (bot._cbExcludeChests && bot._cbExcludeChests.has(block.position.toString())) continue; // e.g. settlement storage we're filling
        try {
            const win = await ops.openContainer(bot, block);
            const items = {};
            for (const it of win.containerItems()) items[it.name] = (items[it.name] || 0) + it.count;
            win.close();
            found.push({ block, items });
        } catch (err) { /* unreachable chest, skip */ }
    }
    cache.set('containers', found);
    return found;
}

async function takeFromContainers(bot, name, count, cache) {
    const containers = await scanContainers(bot, cache);
    for (const c of containers) {
        const need = count - invCount(bot, name);
        if (need <= 0) break;
        if (!c.items[name]) continue;
        try {
            const win = await ops.openContainer(bot, c.block);
            const inChest = win.containerItems().filter(i => i.name === name).reduce((n, i) => n + i.count, 0);
            const n = Math.min(need, inChest);
            if (n > 0) {
                await win.withdraw(itemId(name), null, n);
                log(bot, `Took ${n} ${name} from a chest.`);
            }
            c.items[name] = inChest - n;
            win.close();
        } catch (err) { c.items[name] = 0; }
    }
    return invCount(bot, name) >= count;
}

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
export function blockSourcesFor(name) {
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
    }).filter(v => Object.keys(v.ingredients).length > 0).map(v => fixRecolor(name, v)).filter(Boolean);
}

// Dye recipes accept any colour of bed/wool/carpet as input; only allow re-dyeing from white,
// otherwise the planner may try to make a black bed just to turn it yellow.
const COLOR_RE = /^(white|orange|magenta|light_blue|yellow|lime|pink|gray|light_gray|cyan|purple|blue|brown|green|red|black)_(.+)$/;
// Game data lists dye recipes with black_wool (or black_bed...) standing in for "any colour".
// Re-dye from white instead; drop the pointless white-from-coloured recipe.
function fixRecolor(name, v) {
    const t = name.match(COLOR_RE);
    if (!t) return v;
    const out = {};
    for (const [ing, n] of Object.entries(v.ingredients)) {
        const m = ing.match(COLOR_RE);
        if (m && m[2] === t[2] && m[1] !== t[1]) {
            if (t[1] === 'white') return null;
            out[`white_${m[2]}`] = (out[`white_${m[2]}`] || 0) + n;
            v = { ...v, recolor: { from: ing, to: `white_${m[2]}` } };
        } else out[ing] = (out[ing] || 0) + n;
    }
    return { ...v, ingredients: out };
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
    if (depth > 7) return 100 + 50 * need; // too deep to judge: assume expensive
    const key = `est:${name}:${need}`;
    if (cache.has(key)) return cache.get(key);
    const sub = new Set(path).add(name);
    let best = Infinity;
    if (mobSourceFor(name)) {
        best = need * 4 + (lastBot && findMob(lastBot, mobSourceFor(name), name) ? 0 : 150);
    }
    const stripped = name.match(/^stripped_(.+)$/);
    if (stripped && registry.itemsByName[stripped[1]] && !recipeVariants(name).length) {
        best = Math.min(best, 3 * need + estimate(bot, stripped[1], need, depth + 1, cache, inv, sub));
    }
    if (best === Infinity && (PREFER_GATHER.test(name) || !recipeVariants(name).length)) {
        const src = blockSourcesNearby(bot, name, cache.sources);
        if (src.length) {
            best = need * 2 + src[0].distance / 16;
            const tool = bestHarvestTool(bot, src[0].blockName);
            if (!tool.ok) best += estimate(bot, tool.tool, 1, depth + 1, cache, inv, sub);
        } else if (PREFER_GATHER.test(name) && !cache.sources.get('noExplore')) {
            best = need * 2 + 200; // not in sight, but exploring can find it
            const wood = WOODS.indexOf(name.replace(/_(log|stem)$/, ''));
            if (wood >= 0) best += wood; // prefer common trees (oak, spruce, birch) when guessing
            const toolFor = TOOL_FOR[name];
            if (toolFor && !bot.inventory.items().some(i => i.name.endsWith('_pickaxe'))) best += estimate(bot, toolFor, 1, depth + 1, cache, inv, sub);
        }
    }
    if (PREFER_SMELT.test(name)) {
        const ing = smeltIngredient(name);
        if (ing) best = Math.min(best, 3 + estimate(bot, ing, need, depth + 1, cache, inv, sub));
    }
    if (best === Infinity || isWool(name)) {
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

function pickVariant(bot, name, need, sourceCache, path, exclude = null) {
    const inv = inventoryCounts(bot);
    for (const c of sourceCache.get('containers') || []) for (const [k, v] of Object.entries(c.items)) inv[k] = (inv[k] || 0) + v;
    const cache = new Map(); cache.sources = sourceCache; // fresh estimates for the current inventory
    const sub = new Set(path).add(name);
    return recipeVariants(name).filter(v => !exclude || !exclude.has(JSON.stringify(v.ingredients))).map(v => {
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

    // 0. already in a nearby chest? take it instead of making it
    if (await takeFromContainers(bot, name, count, cache)) return true;
    if (bot.interrupt_code) return false;

    // 0b. animals (wool, leather, food...) and stripped logs
    const dyedWool = isWool(name) && name !== 'white_wool';
    if (mobSourceFor(name) && (!dyedWool || findMob(bot, mobSourceFor(name), name))) {
        if (await obtainFromMob(bot, name, count, depth, cache, sub)) return true;
        if (bot.interrupt_code) return false;
        if (!isWool(name)) return false; // wool can still be crafted from string or dyed below
    }
    if (/^stripped_/.test(name) && !recipeVariants(name).length) {
        return obtainStripped(bot, name, count, depth, cache, sub);
    }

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
    let { v, times } = choice;
    const tried = new Set();
    // getting one ingredient can use up another (sticks eat planks), so loop until all are present at once
    for (let pass = 0; pass < 6; pass++) {
        const missing = Object.entries(v.ingredients).filter(([ing, n]) => invCount(bot, ing) < n * times);
        if (!missing.length) break;
        let failed = null;
        for (const [ing, n] of missing) {
            if (!await obtainItem(bot, ing, n * times, depth + 1, cache, sub)) { failed = `${n * times} ${ing}`; break; }
        }
        if (!failed) continue;
        if (bot.interrupt_code) return false;
        // what we know about the world may have changed (e.g. exploring found birch instead of oak): try another recipe once
        tried.add(JSON.stringify(v.ingredients));
        for (const k of [...cache.keys()]) if (k.startsWith('src:')) cache.delete(k);
        const retry = pickVariant(bot, name, need, cache, path, tried);
        if (!retry || tried.size > 2) { log(bot, `Couldn't get ${failed} for ${name}.`); return false; }
        ({ v, times } = retry);
    }
    if (v.needsTable && !ops.nearestBlock(bot, 'crafting_table', 16) && invCount(bot, 'crafting_table') === 0) {
        if (!await obtainItem(bot, 'crafting_table', 1, depth + 1, cache, sub)) return false;
        // the table cost planks; top the ingredients back up
        for (const [ing, n] of Object.entries(v.ingredients)) {
            if (invCount(bot, ing) < n * times && !await obtainItem(bot, ing, n * times, depth + 1, cache, sub)) return false;
        }
    }
    if (v.recolor) await ops.craftRecolored(bot, name, times, v.recolor);
    else await ops.craftRecipe(bot, name, times);
    return invCount(bot, name) >= count;
}

async function gather(bot, name, count, depth, cache, path) {
    for (let attempt = 0; attempt < 3 && invCount(bot, name) < count; attempt++) {
        cache.delete(`src:${name}`);
        let sources = blockSourcesNearby(bot, name, cache);
        if (!sources.length) {
            if (cache.get('noExplore')) { log(bot, `No ${name} nearby.`); return false; }
            log(bot, `No ${name} source within ${SEARCH_RANGE} blocks; going to look for some.`);
            const anyTree = /_(log|stem)$/.test(name);
            const found = await exploreFor(bot, name, cache, () => {
                cache.delete(`src:${name}`);
                if (blockSourcesNearby(bot, name, cache).length > 0) return true;
                return anyTree && WOODS.some(w => ops.nearestBlock(bot, `${w}_log`, SEARCH_RANGE));
            });
            if (!found) return false;
            sources = blockSourcesNearby(bot, name, cache);
            if (!sources.length) return false; // found a different kind (e.g. birch, not oak); caller picks another recipe
        }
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

// "planks" / "oak_planks" when only birch is around: any wood type is fine for the player.
const WOODS = ['oak', 'spruce', 'birch', 'jungle', 'acacia', 'dark_oak', 'mangrove', 'cherry', 'pale_oak', 'crimson', 'warped'];
export async function obtainFlexible(bot, name, count = 1) {
    registry = bot.registry; lastBot = bot;
    const m = name.match(/^(?:([a-z_]+?)_)?(planks|log|logs|wood)$/);
    const exact = registry.itemsByName[name];
    if (!m) {
        if (!exact) return { ok: false, item: name };
        return { ok: await obtainItem(bot, name, count, 0, new Map()), item: name };
    }
    const kind = m[2] === 'planks' ? 'planks' : 'log';
    const variant = w => (kind === 'log' && (w === 'crimson' || w === 'warped')) ? `${w}_stem` : `${w}_${kind}`;
    const carried = new Set(bot.inventory.items().map(i => i.name.replace(/_(log|planks|stem)$/, '')));
    const order = [...WOODS.filter(w => carried.has(w)), ...WOODS.filter(w => !carried.has(w))];
    const candidates = [...new Set([...(exact ? [name] : []), ...order.map(variant)])].filter(c => registry.itemsByName[c]);
    // pass 1: any wood type we can make from what's carried, in chests or in sight (no exploring)
    const nearby = new Map(); nearby.set('noExplore', true);
    for (const c of candidates) {
        if (await obtainItem(bot, c, count, 0, nearby)) return { ok: true, item: c };
        if (bot.interrupt_code) return { ok: false, item: name };
    }
    // pass 2: go exploring for the first choice
    const first = candidates[0];
    return { ok: await obtainItem(bot, first, count, 0, new Map()), item: first };
}

// ---- furnaces ----
const FUEL_ITEMS = /^(coal|charcoal|coal_block|blaze_rod|lava_bucket|stick|dried_kelp_block|[a-z_]+_planks)$/;

async function nearbyFurnace(bot, cache) {
    let furnace = ops.nearestBlock(bot, 'furnace', 16);
    if (furnace) return furnace;
    if (invCount(bot, 'furnace') === 0 && !await obtainItem(bot, 'furnace', 1, 0, cache)) return null;
    const pos = world.getNearestFreeSpace(bot, 1, 6);
    if (!pos) { log(bot, 'No free space to place a furnace.'); return null; }
    await skills.placeBlock(bot, 'furnace', pos.x, pos.y, pos.z);
    return ops.nearestBlock(bot, 'furnace', 16);
}

// Put an item into the nearest furnace: fuel (coal, charcoal, planks...) goes in the fuel slot,
// anything else in the input slot. Fetches the item from nearby chests if the bot isn't carrying it.
export async function putInFurnace(bot, name, num) {
    registry = bot.registry; lastBot = bot;
    const cache = new Map();
    if (!registry.itemsByName[name]) { log(bot, `"${name}" is not an item id.`); return false; }
    if (invCount(bot, name) < num) await takeFromContainers(bot, name, num, cache);
    const n = Math.min(num, invCount(bot, name));
    if (n <= 0) { log(bot, `I don't have any ${name}, and there's none in nearby chests.`); return false; }
    const block = await nearbyFurnace(bot, cache);
    if (!block) { log(bot, 'There is no furnace nearby and I could not make one.'); return false; }
    await skills.goToPosition(bot, block.position.x, block.position.y, block.position.z, 2);
    const furnace = await bot.openFurnace(bot.blockAt(block.position));
    const asFuel = FUEL_ITEMS.test(name);
    try {
        if (asFuel) await furnace.putFuel(itemId(name), null, n);
        else await furnace.putInput(itemId(name), null, n);
        const describe = it => it ? `${it.count} ${it.name}` : 'empty';
        log(bot, `Put ${n} ${name} in the furnace as ${asFuel ? 'fuel' : 'input'}. Furnace now: input ${describe(furnace.inputItem())}, fuel ${describe(furnace.fuelItem())}, output ${describe(furnace.outputItem())}.`);
    } catch (err) {
        log(bot, `Couldn't put ${name} in the furnace: ${err.message}`);
        return false;
    } finally {
        furnace.close();
    }
    return true;
}

// Smelt from scratch: get the input (chests or world), a furnace and enough fuel, then smelt and collect.
export async function smeltSmart(bot, input, num) {
    registry = bot.registry; lastBot = bot;
    return smelt(bot, null, input, num, 0, new Map(), new Set());
}

// ---- exploring, trip prep, getting home safely ----

// Rough best depth (y level) for each underground resource in 1.18+ worlds.
const ORE_DEPTH = {
    coal: 48, raw_iron: 16, iron_ore: 16, raw_copper: 48, copper_ore: 48, raw_gold: -16, gold_ore: -16,
    redstone: -58, redstone_ore: -58, lapis_lazuli: 0, lapis_ore: 0, diamond: -58, diamond_ore: -58,
    emerald: 100, cobblestone: 50, cobbled_deepslate: -10, deepslate: -10,
    // underground structures, for finding them on foot
    mineshaft: 20, ancient_city: -51, trial_chambers: -30,
};
const isUndergroundTarget = name => ORE_DEPTH[name] !== undefined || /_ore$|^raw_/.test(name);
const isNight = bot => { const t = bot.time?.timeOfDay ?? 0; return t > 12300 && t < 23500; };

export async function goalWithTimeout(bot, goal, seconds) {
    const timer = new Promise(resolve => setTimeout(() => resolve('timeout'), seconds * 1000));
    const run = skills.goToGoal(bot, goal).then(() => 'ok').catch(() => 'fail');
    const result = await Promise.race([run, timer]);
    if (result === 'timeout') bot.pathfinder.stop();
    return result === 'ok';
}

// One exploration step: dig down toward the right depth, strip-mine sideways once there,
// or walk ~80 blocks across the surface for things like logs and sand.
export async function exploreStep(bot, name, step) {
    const pos = bot.entity.position;
    const dirs = [[1, 0], [0, 1], [-1, 0], [0, -1]];
    const [dx, dz] = dirs[step % 4];
    if (isUndergroundTarget(name)) {
        const targetY = ORE_DEPTH[name] ?? 16;
        if (pos.y > targetY + 4) {
            const downTo = Math.max(targetY, Math.floor(pos.y) - 24); // 24 blocks at a time
            log(bot, `Digging down toward y=${targetY} to look for ${name} (now y=${Math.floor(pos.y)}).`);
            return goalWithTimeout(bot, new pf.goals.GoalY(downTo), 90);
        }
        log(bot, `Tunnelling ${dx ? (dx > 0 ? 'east' : 'west') : (dz > 0 ? 'south' : 'north')} at y=${Math.floor(pos.y)} to look for ${name}.`);
        return goalWithTimeout(bot, new pf.goals.GoalNearXZ(Math.floor(pos.x) + dx * 32, Math.floor(pos.z) + dz * 32, 2), 120);
    }
    // on the surface: head for a biome where it's common if one is in sight, otherwise keep
    // walking the same way (craftbot_seen.js fills in ops.pickHeading)
    const h = ops.pickHeading ? ops.pickHeading(bot, name) : null;
    if (h) {
        log(bot, `Walking ${h.why} to look for ${name}.`);
        const ok = await goalWithTimeout(bot, new pf.goals.GoalNearXZ(Math.floor(pos.x + h.dx * 80), Math.floor(pos.z + h.dz * 80), 4), 90);
        if (bot.entity.position.distanceTo(pos) < 20) bot._cbHeading = (bot._cbHeading ?? 0) + Math.PI / 2; // blocked: turn
        return ok;
    }
    log(bot, `Walking ${dx ? (dx > 0 ? 'east' : 'west') : (dz > 0 ? 'south' : 'north')} to look for ${name}.`);
    return goalWithTimeout(bot, new pf.goals.GoalNearXZ(Math.floor(pos.x) + dx * 80, Math.floor(pos.z) + dz * 80, 4), 90);
}

// Before heading out: a weapon, torches, food and any armor from nearby chests. Best effort.
export async function prepareForTrip(bot, cache = new Map()) {
    registry = bot.registry; lastBot = bot;
    const wasNoExplore = cache.get('noExplore');
    cache.set('noExplore', true); // prep uses only what's nearby; no side trips
    try { await prepareInner(bot, cache); } finally { if (!wasNoExplore) cache.delete('noExplore'); }
}

async function prepareInner(bot, cache) {
    const have = n => invCount(bot, n) > 0;
    const notes = [];
    if (!bot.inventory.items().some(i => /_sword$/.test(i.name))) {
        if (await takeFromContainers(bot, 'iron_sword', 1, cache) || await obtainItem(bot, 'stone_sword', 1, 0, cache)) notes.push('sword');
    }
    // armor sitting in chests: take it (armor manager puts it on)
    const containers = await scanContainers(bot, cache);
    for (const c of containers) for (const item of Object.keys(c.items)) {
        if (/_(helmet|chestplate|leggings|boots)$/.test(item) && c.items[item] > 0 && !have(item)) {
            if (await takeFromContainers(bot, item, 1, cache)) notes.push(item);
        }
    }
    // food: anything edible in chests, up to 8
    const foods = registry.foodsByName || {};
    let food = bot.inventory.items().filter(i => foods[i.name]).reduce((n, i) => n + i.count, 0);
    for (const c of containers) for (const item of Object.keys(c.items)) {
        if (food >= 8) break;
        if (foods[item] && c.items[item] > 0 && !/rotten_flesh|spider_eye|poisonous_potato|pufferfish/.test(item)) {
            const want = Math.min(8 - food, c.items[item]);
            if (await takeFromContainers(bot, item, invCount(bot, item) + want, cache)) { food += want; notes.push(item); }
        }
    }
    if (invCount(bot, 'torch') < 8) {
        if (await obtainItem(bot, 'torch', 16, 0, cache)) notes.push('torches');
    }
    log(bot, notes.length ? `Ready for the trip: ${[...new Set(notes)].join(', ')}.` : 'Heading out with what I have.');
    if (food === 0) log(bot, 'Warning: I have no food with me.');
}

// Called by gather() when nothing is in range.
export async function exploreFor(bot, name, cache, tryFind, maxSteps = 6) {
    registry = bot.registry;
    const home = bot.entity.position.clone();
    // bring a pickaxe good enough for the ore before heading underground
    const tool = TOOL_FOR[name];
    if (tool) {
        const tier = PICK_TIERS.indexOf(tool);
        const hasGoodEnough = PICK_TIERS.slice(tier).some(p => invCount(bot, p) > 0);
        if (!hasGoodEnough && !await obtainItem(bot, tool, 1, 0, cache)) log(bot, `Going without a ${tool}.`);
    }
    // somewhere we've seen it before? go there first (craftbot_seen.js fills in ops.recall)
    if (ops.recall && await ops.recall(bot, name, tryFind)) return true;
    if (!cache.has('prepared')) { cache.set('prepared', true); await prepareForTrip(bot, cache); }
    bot._cbExplored = true;
    for (let step = 0; step < maxSteps; step++) {
        if (bot.interrupt_code) return false;
        if (isNight(bot) && !isUndergroundTarget(name)) {
            log(bot, `It's getting dark, heading back instead of searching for ${name}.`);
            await goalWithTimeout(bot, new pf.goals.GoalNear(home.x, home.y, home.z, 3), 120);
            return false;
        }
        await ops.exploreStep(bot, name, step);
        if (tryFind()) return true;
    }
    log(bot, `Searched a while and found no ${name}.`);
    return false;
}

// Low health: go to the player we're helping if we can see them, otherwise get distance from danger.
export async function retreat(bot, playerName) {
    const target = (playerName && bot.players[playerName]?.entity) ||
        Object.values(bot.players).map(p => p.entity).filter(e => e && e !== bot.entity)
            .sort((a, b) => a.position.distanceTo(bot.entity.position) - b.position.distanceTo(bot.entity.position))[0];
    const food = bot.inventory.items().find(i => bot.registry.foodsByName?.[i.name]);
    if (target) {
        const p = target.position;
        await goalWithTimeout(bot, new pf.goals.GoalNear(p.x, p.y, p.z, 2), 30);
    } else if (getHome(bot)) {
        await goHome(bot, 'hurt');
    } else {
        await skills.moveAway(bot, 20);
    }
    if (food && bot.food < 20) { try { await bot.equip(food, 'hand'); await bot.consume(); } catch (e) { /* not hungry or interrupted */ } }
}

// ---- home (saved to bots/<name>/craftbot_places.json so it survives restarts) ----
function placesFile(bot) { return path.join('bots', bot.username, 'craftbot_places.json'); }
function readPlaces(bot) {
    try { return JSON.parse(fs.readFileSync(placesFile(bot), 'utf8')); } catch (e) { return {}; }
}
export function getHome(bot) { return readPlaces(bot).home || null; }

// Named spots ("village", "desert_pyramid", "diamond_ore") saved next to home.
export function savePlace(bot, name, pos, note = '') {
    const places = readPlaces(bot);
    places.spots = places.spots || {};
    const key = String(name).toLowerCase().replace(/\s+/g, '_');
    places.spots[key] = { x: Math.floor(pos.x), y: Math.floor(pos.y), z: Math.floor(pos.z), note, saved: new Date().toISOString() };
    fs.mkdirSync(path.dirname(placesFile(bot)), { recursive: true });
    fs.writeFileSync(placesFile(bot), JSON.stringify(places, null, 2));
    return key;
}
export function getPlace(bot, name) {
    const spots = readPlaces(bot).spots || {};
    const key = String(name).toLowerCase().replace(/\s+/g, '_');
    if (key === 'home') return getHome(bot);
    if (spots[key]) return spots[key];
    // "village" finds "village_2"; nearest match wins
    const p = bot.entity.position;
    const hits = Object.entries(spots).filter(([k]) => k.includes(key))
        .sort(([, a], [, b]) => Math.hypot(a.x - p.x, a.z - p.z) - Math.hypot(b.x - p.x, b.z - p.z));
    return hits.length ? hits[0][1] : null;
}
export function listPlaces(bot) {
    const places = readPlaces(bot);
    return { home: places.home || null, spots: places.spots || {} };
}

// Run a server command (CraftBot is op) and collect the server's reply lines.
// Stops waiting early once a line matches `until`.
export async function serverCommand(bot, command, { waitMs = 1500, until = null } = {}) {
    const lines = [];
    let done;
    const finished = new Promise(r => { done = r; });
    const onMsg = (text, position) => {
        if (position === 'chat') return;
        const line = String(text).trim();
        if (!line || line.startsWith('<')) return;
        lines.push(line);
        if (until && until.test(line)) done();
    };
    bot.on('messagestr', onMsg);
    try {
        bot.chat(command);
        await Promise.race([finished, new Promise(r => setTimeout(r, waitMs))]);
    } finally {
        bot.removeListener('messagestr', onMsg);
    }
    return lines;
}
export function setHome(bot, pos = bot.entity.position) {
    const places = readPlaces(bot);
    places.home = { x: Math.floor(pos.x), y: Math.floor(pos.y), z: Math.floor(pos.z) };
    fs.mkdirSync(path.dirname(placesFile(bot)), { recursive: true });
    fs.writeFileSync(placesFile(bot), JSON.stringify(places, null, 2));
    return places.home;
}
export async function goHome(bot, reason = '') {
    const home = getHome(bot);
    if (!home) { log(bot, 'I don\'t have a home set. Stand at home and tell me to set home here.'); return false; }
    if (bot.entity.position.distanceTo(new bot.entity.position.constructor(home.x, home.y, home.z)) <= 4) return true;
    log(bot, `Heading home to ${home.x}, ${home.y}, ${home.z}${reason ? ` (${reason})` : ''}.`);
    // from underground, get to the surface first so the path home is simple
    if (bot.entity.position.y < home.y - 8) await goalWithTimeout(bot, new pf.goals.GoalY(home.y), 120);
    const ok = await goalWithTimeout(bot, new pf.goals.GoalNear(home.x, home.y, home.z, 2), 180);
    log(bot, ok ? 'I\'m home.' : 'I couldn\'t find a way home from here.');
    return ok;
}
export { isNight };

// ---- items that come from animals, and stripped logs ----
const WOOL_COLORS = ['white', 'orange', 'magenta', 'light_blue', 'yellow', 'lime', 'pink', 'gray', 'light_gray', 'cyan', 'purple', 'blue', 'brown', 'green', 'red', 'black'];
const MOB_SOURCES = {
    leather: ['cow', 'mooshroom'], beef: ['cow'], porkchop: ['pig'], chicken: ['chicken'], feather: ['chicken'],
    mutton: ['sheep'], rabbit: ['rabbit'], rabbit_hide: ['rabbit'], ink_sac: ['squid'], string: ['spider'],
    bone: ['skeleton'], rotten_flesh: ['zombie'], gunpowder: ['creeper'], egg: [],
};
for (const c of WOOL_COLORS) MOB_SOURCES[`${c}_wool`] = ['sheep'];
const isWool = name => /_wool$/.test(name) && WOOL_COLORS.includes(name.replace(/_wool$/, ''));
const mobSourceFor = name => MOB_SOURCES[name] && MOB_SOURCES[name].length ? MOB_SOURCES[name] : null;

function sheepInfo(e) {
    const raw = e.metadata?.[17];
    if (typeof raw !== 'number') return { color: null, sheared: false };
    return { color: WOOL_COLORS[raw & 15], sheared: (raw & 16) !== 0 };
}

function findMob(bot, mobs, name) {
    return bot.nearestEntity(e => {
        if (!mobs.includes(e.name) || e.position.distanceTo(bot.entity.position) > SEARCH_RANGE) return false;
        if (e.metadata?.[16] === true) return false; // baby
        if (isWool(name) && e.name === 'sheep') {
            const info = sheepInfo(e);
            if (info.sheared) return false;
            if (info.color && info.color !== name.replace(/_wool$/, '')) return false;
        }
        return true;
    });
}

async function obtainFromMob(bot, name, count, depth, cache, path) {
    const mobs = mobSourceFor(name);
    if (!mobs) return false;
    // wool: shear if we have (or can cheaply make) shears; otherwise kill the sheep (1 wool each)
    let useShears = false;
    if (isWool(name)) {
        useShears = invCount(bot, 'shears') > 0;
        if (!useShears && invCount(bot, 'iron_ingot') >= 2) useShears = await obtainItem(bot, 'shears', 1, depth + 1, cache, path);
    }
    for (let tries = 0; tries < 12 && invCount(bot, name) < count; tries++) {
        if (bot.interrupt_code) return false;
        let mob = findMob(bot, mobs, name);
        if (!mob) {
            if (cache.get('noExplore')) { log(bot, `No ${mobs[0]} nearby for ${name}.`); return false; }
            log(bot, `No ${mobs[0]} nearby; going to look for one.`);
            const found = await exploreFor(bot, mobs[0], cache, () => !!findMob(bot, mobs, name));
            if (!found) return false;
            mob = findMob(bot, mobs, name);
        }
        if (useShears) await ops.shearMob(bot, mob);
        else await ops.killMob(bot, mob);
    }
    return invCount(bot, name) >= count;
}

// stripped_oak_log etc.: place a normal log, use an axe on it, break it again
async function obtainStripped(bot, name, count, depth, cache, path) {
    const m = name.match(/^stripped_(.+)$/);
    const base = m && m[1];
    if (!base || !registry.itemsByName[base]) return false;
    const axes = ['netherite_axe', 'diamond_axe', 'iron_axe', 'stone_axe', 'golden_axe', 'wooden_axe'];
    if (!axes.some(a => invCount(bot, a) > 0) && !await obtainItem(bot, 'wooden_axe', 1, depth + 1, cache, path)) return false;
    for (let tries = 0; tries < count * 2 && invCount(bot, name) < count; tries++) {
        if (bot.interrupt_code) return false;
        if (invCount(bot, base) < 1 && !await obtainItem(bot, base, 1, depth + 1, cache, path)) return false;
        if (!await ops.stripLog(bot, base, axes)) return false;
    }
    log(bot, `Made ${invCount(bot, name)} ${name}.`);
    return invCount(bot, name) >= count;
}

// "use the stone axe": hold the item if we have it, or take it from a nearby chest. Never crafts.
export async function equipFromAnywhere(bot, name) {
    if (name !== 'hand' && invCount(bot, name) === 0) {
        await takeFromContainers(bot, name, 1, new Map());
        if (invCount(bot, name) === 0) {
            log(bot, `I don't have a ${name} and there isn't one in the chests nearby. I did not craft one; ask me to make one if you want it.`);
            return false;
        }
    }
    return await skills.equip(bot, name);
}
