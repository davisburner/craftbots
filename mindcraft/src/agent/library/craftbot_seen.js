// CraftBots: what CraftBot has seen and where, plus general Minecraft know-how about where
// things are found (biomes for mobs and blocks, signature blocks for structures).
// Finds structures on foot: no /locate.
import fs from 'fs';
import path from 'path';
import pf from 'mineflayer-pathfinder';
import * as skills from './skills.js';
import * as cb from './craftbot_skills.js';
import { travelTo } from './craftbot_explore.js';

const log = (bot, msg) => skills.log(bot, msg);

// ---------------------------------------------------------------- know-how

const ORES = ['coal', 'iron', 'copper', 'gold', 'redstone', 'lapis', 'diamond', 'emerald'].map(o => `${o}_ore`);
const WOODS = ['oak', 'spruce', 'birch', 'jungle', 'acacia', 'dark_oak', 'mangrove', 'cherry', 'pale_oak'];
const RESOURCE_BLOCKS = [
    ...ORES, ...ORES.map(o => `deepslate_${o}`), 'nether_quartz_ore', 'ancient_debris',
    ...WOODS.map(w => `${w}_log`), 'sand', 'red_sand', 'clay', 'sugar_cane', 'cactus', 'bamboo', 'pumpkin', 'melon',
    'bee_nest', 'sweet_berry_bush', 'cocoa', 'brown_mushroom', 'red_mushroom', 'spawner', 'amethyst_cluster', 'obsidian',
];
const JOB_BLOCKS = ['composter', 'lectern', 'smoker', 'blast_furnace', 'cartography_table', 'fletching_table',
    'smithing_table', 'stonecutter', 'loom', 'grindstone', 'brewing_stand'];
const SIGNATURE_BLOCKS = ['bell', ...JOB_BLOCKS, 'blue_terracotta', 'orange_terracotta', 'tripwire_hook', 'mossy_cobblestone',
    'chiseled_stone_bricks', 'cauldron', 'white_carpet', 'snow_block', 'crying_obsidian', 'netherrack', 'reinforced_deepslate',
    'trial_spawner', 'vault', 'suspicious_gravel', 'suspicious_sand', 'prismarine_bricks', 'dark_prismarine', 'sea_lantern', 'cobweb', 'rail'];
const NOTABLE_MOBS = ['sheep', 'cow', 'pig', 'chicken', 'horse', 'donkey', 'llama', 'goat', 'rabbit', 'wolf', 'fox', 'cat',
    'parrot', 'panda', 'bee', 'turtle', 'mooshroom', 'polar_bear', 'camel', 'armadillo', 'villager', 'wandering_trader',
    'witch', 'pillager', 'vindicator', 'evoker', 'iron_golem', 'guardian', 'elder_guardian'];

const GRASSY = ['plains', 'sunflower_plains', 'meadow', 'forest', 'flower_forest', 'birch_forest', 'savanna', 'taiga', 'cherry_grove'];
// where to look for things when none are in sight
export const BIOMES_FOR = {
    sheep: GRASSY, cow: GRASSY, pig: GRASSY, chicken: GRASSY, horse: ['plains', 'sunflower_plains', 'savanna', 'meadow'],
    donkey: ['plains', 'savanna', 'meadow'], llama: ['savanna', 'windswept_hills'], goat: ['snowy_slopes', 'jagged_peaks', 'frozen_peaks', 'grove'],
    rabbit: ['desert', 'snowy_plains', 'flower_forest', 'taiga', 'meadow', 'cherry_grove'], wolf: ['forest', 'taiga', 'snowy_taiga', 'grove', 'savanna'],
    fox: ['taiga', 'snowy_taiga', 'old_growth_spruce_taiga', 'old_growth_pine_taiga', 'grove'], parrot: ['jungle', 'sparse_jungle', 'bamboo_jungle'],
    panda: ['bamboo_jungle', 'jungle'], mooshroom: ['mushroom_fields'], polar_bear: ['snowy_plains', 'ice_spikes', 'frozen_ocean'],
    turtle: ['beach'], camel: ['desert'], armadillo: ['savanna', 'badlands'], bee: ['flower_forest', 'meadow', 'plains', 'sunflower_plains', 'cherry_grove'],
    sand: ['desert', 'beach'], red_sand: ['badlands', 'eroded_badlands', 'wooded_badlands'], cactus: ['desert', 'badlands'],
    clay: ['swamp', 'mangrove_swamp', 'river', 'lush_caves'], sugar_cane: ['river', 'beach', 'swamp', 'desert'],
    bamboo: ['bamboo_jungle', 'jungle'], melon: ['jungle', 'sparse_jungle'], pumpkin: ['plains', 'meadow', 'taiga'],
    sweet_berry_bush: ['taiga', 'snowy_taiga', 'old_growth_spruce_taiga'], cocoa: ['jungle'], brown_mushroom: ['dark_forest', 'swamp', 'mushroom_fields'],
    red_mushroom: ['dark_forest', 'swamp', 'mushroom_fields'], emerald_ore: ['windswept_hills', 'meadow', 'grove', 'snowy_slopes', 'jagged_peaks', 'stony_peaks'],
    oak_log: ['forest', 'plains', 'flower_forest', 'dark_forest', 'swamp'], spruce_log: ['taiga', 'snowy_taiga', 'old_growth_spruce_taiga', 'grove'],
    birch_log: ['birch_forest', 'old_growth_birch_forest', 'forest'], jungle_log: ['jungle', 'sparse_jungle', 'bamboo_jungle'],
    acacia_log: ['savanna', 'savanna_plateau'], dark_oak_log: ['dark_forest'], mangrove_log: ['mangrove_swamp'], cherry_log: ['cherry_grove'],
    pale_oak_log: ['pale_garden'],
    village: ['plains', 'sunflower_plains', 'desert', 'savanna', 'taiga', 'snowy_plains', 'meadow'],
    desert_temple: ['desert'], jungle_temple: ['jungle', 'bamboo_jungle'], witch_hut: ['swamp'], igloo: ['snowy_plains', 'snowy_taiga'],
    pillager_outpost: ['plains', 'desert', 'savanna', 'taiga', 'snowy_plains', 'meadow', 'grove', 'cherry_grove'],
    ocean_monument: ['deep_ocean', 'deep_cold_ocean', 'deep_lukewarm_ocean', 'deep_frozen_ocean'], woodland_mansion: ['dark_forest'],
    trail_ruins: ['taiga', 'snowy_taiga', 'old_growth_spruce_taiga', 'old_growth_pine_taiga', 'old_growth_birch_forest', 'jungle'],
};

// How to recognize a structure from what's in view. s.b = block counts, s.e = mob counts, s.biome.
const has = (s, ...names) => names.some(n => (s.b[n] || 0) > 0);
export const STRUCTURE_RULES = {
    village: s => has(s, 'bell') || JOB_BLOCKS.filter(n => s.b[n]).length >= 3,
    desert_temple: s => has(s, 'blue_terracotta') && has(s, 'orange_terracotta') && /desert/.test(s.biome),
    jungle_temple: s => has(s, 'tripwire_hook') && has(s, 'mossy_cobblestone', 'chiseled_stone_bricks') && /jungle/.test(s.biome),
    witch_hut: s => (s.e.witch || 0) > 0 || (has(s, 'cauldron') && /swamp/.test(s.biome)),
    igloo: s => has(s, 'white_carpet') && has(s, 'snow_block') && /snow/.test(s.biome),
    pillager_outpost: s => (s.e.pillager || 0) >= 2,
    ocean_monument: s => has(s, 'prismarine_bricks', 'dark_prismarine') || (s.e.elder_guardian || 0) > 0,
    woodland_mansion: s => (s.e.vindicator || 0) + (s.e.evoker || 0) > 0,
    mineshaft: s => has(s, 'rail') && has(s, 'cobweb'),
    ruined_portal: s => has(s, 'crying_obsidian', 'netherrack'),
    ancient_city: s => has(s, 'reinforced_deepslate'),
    trial_chambers: s => has(s, 'trial_spawner', 'vault'),
    trail_ruins: s => has(s, 'suspicious_gravel') && !/ocean/.test(s.biome),
};
const UNDERGROUND = new Set(['mineshaft', 'ancient_city', 'trial_chambers']);
const SIGNS = { // which signature blocks mark the structure's spot
    village: ['bell', ...JOB_BLOCKS], desert_temple: ['blue_terracotta'], jungle_temple: ['tripwire_hook', 'chiseled_stone_bricks'],
    witch_hut: ['cauldron'], igloo: ['white_carpet'], ocean_monument: ['prismarine_bricks', 'dark_prismarine'], mineshaft: ['rail'],
    ruined_portal: ['crying_obsidian', 'netherrack'], ancient_city: ['reinforced_deepslate'], trial_chambers: ['trial_spawner', 'vault'],
    trail_ruins: ['suspicious_gravel'],
};
const ALIASES = {
    desert_pyramid: 'desert_temple', pyramid: 'desert_temple', jungle_pyramid: 'jungle_temple', swamp_hut: 'witch_hut',
    outpost: 'pillager_outpost', monument: 'ocean_monument', mansion: 'woodland_mansion', portal: 'ruined_portal',
    trial_chamber: 'trial_chambers', trail_ruin: 'trail_ruins', city: 'ancient_city',
};
const UNSUPPORTED = { stronghold: 'Strongholds can only be tracked down with eyes of ender, which I can\'t make yet.',
    buried_treasure: 'Buried treasure needs a treasure map from a shipwreck or ocean ruin.',
    shipwreck: 'Shipwrecks are underwater and hard for me to spot. I\'ll tell you if I pass one on a beach.' };

function clean(text) {
    return String(text || '').toLowerCase().replace(/^minecraft:/, '').replace(/^((a|an|the|nearest|closest|some)\s+)+/, '')
        .replace(/[^a-z_ ]/g, '').trim().replace(/\s+/g, '_');
}

// "a desert temple" -> structure desert_temple; "cherry grove" -> biome; "diamonds" -> diamond_ore ...
export function classify(text) {
    const t = clean(text);
    for (const c of [t, t.replace(/s$/, ''), t.replace(/es$/, ''), t.replace(/ies$/, 'y')]) {
        const key = ALIASES[c] || c;
        if (STRUCTURE_RULES[key]) return { kind: 'structure', key };
        if (UNSUPPORTED[key]) return { kind: 'unsupported', key };
    }
    if (/_villages?$/.test(t)) return { kind: 'structure', key: 'village' };
    return { kind: 'other', key: t };
}

// ---------------------------------------------------------------- looking around

const biomeAt = (bot, pos) => { try { return bot.blockAt(pos)?.biome?.name || ''; } catch (e) { return ''; } };

function scan(bot, range = 32) {
    const here = bot.entity.position;
    const s = { b: {}, at: {}, e: {}, eAt: {}, biome: biomeAt(bot, here.floored()) };
    const reg = bot.registry;
    const ids = [...RESOURCE_BLOCKS, ...SIGNATURE_BLOCKS].map(n => reg.blocksByName[n]?.id).filter(id => id !== undefined);
    const positions = bot.findBlocks({ matching: ids, maxDistance: range, count: 400 });
    for (const p of positions) {
        const b = bot.blockAt(p);
        if (!b) continue;
        s.b[b.name] = (s.b[b.name] || 0) + 1;
        const cur = s.at[b.name];
        if (!cur || cur.distanceTo(here) > p.distanceTo(here)) s.at[b.name] = p;
    }
    for (const e of Object.values(bot.entities)) {
        if (e === bot.entity || !NOTABLE_MOBS.includes(e.name) || e.position.distanceTo(here) > 48) continue;
        s.e[e.name] = (s.e[e.name] || 0) + 1;
        if (!s.eAt[e.name]) s.eAt[e.name] = e.position.floored();
    }
    return s;
}

export function detectStructures(bot, s = scan(bot, 48)) {
    const out = {};
    for (const [key, rule] of Object.entries(STRUCTURE_RULES)) {
        if (!rule(s)) continue;
        const sign = (SIGNS[key] || []).find(n => s.at[n]);
        out[key] = sign ? s.at[sign] : bot.entity.position.floored();
    }
    return out;
}

// ---------------------------------------------------------------- memory (bots/<name>/craftbot_seen.json)

const seenFile = bot => path.join('bots', bot.username, 'craftbot_seen.json');
const memo = new WeakMap();
function load(bot) {
    if (!memo.has(bot)) {
        let data = {};
        try { data = JSON.parse(fs.readFileSync(seenFile(bot), 'utf8')); } catch (e) { /* first run */ }
        memo.set(bot, { data, dirty: false });
    }
    return memo.get(bot);
}
function save(bot, force = false) {
    const m = load(bot);
    if (!m.dirty && !force) return;
    fs.mkdirSync(path.dirname(seenFile(bot)), { recursive: true });
    fs.writeFileSync(seenFile(bot), JSON.stringify(m.data));
    m.dirty = false;
}

// store under the name people use: deepslate_iron_ore -> iron_ore
const memKey = name => name.replace(/^deepslate_(.*_ore)$/, '$1');

export function remember(bot, key, pos, count = 1) {
    const m = load(bot);
    const list = m.data[key] = m.data[key] || [];
    const near = list.find(e => Math.hypot(e.x - pos.x, e.z - pos.z) < 48 && Math.abs(e.y - pos.y) < 24);
    const now = Date.now();
    if (near) { near.t = now; near.n = Math.max(near.n || 1, count); }
    else {
        list.push({ x: Math.floor(pos.x), y: Math.floor(pos.y), z: Math.floor(pos.z), t: now, n: count });
        if (list.length > 25) list.sort((a, b) => b.t - a.t).length = 25;
    }
    m.dirty = true;
}

export function forget(bot, key, pos) {
    const m = load(bot);
    if (!m.data[key]) return;
    m.data[key] = m.data[key].filter(e => Math.hypot(e.x - pos.x, e.z - pos.z) >= 16 || Math.abs(e.y - pos.y) >= 16);
    m.dirty = true;
}

export function lookAround(bot) {
    if (!bot.entity) return;
    const s = scan(bot);
    for (const [name, n] of Object.entries(s.b)) if (RESOURCE_BLOCKS.includes(name)) remember(bot, memKey(name), s.at[name], n);
    for (const [name, n] of Object.entries(s.e)) remember(bot, name, s.eAt[name], n);
    if (s.biome) remember(bot, `biome:${s.biome}`, bot.entity.position);
    for (const [key, pos] of Object.entries(detectStructures(bot, s))) {
        const fresh = !(load(bot).data[`structure:${key}`] || []).some(e => Math.hypot(e.x - pos.x, e.z - pos.z) < 96);
        remember(bot, `structure:${key}`, pos);
        if (fresh) {
            const placeKey = savePlaceUnique(bot, key, pos);
            log(bot, `Spotted a ${key.replace(/_/g, ' ')} at ${pos.x}, ${pos.y}, ${pos.z} (saved as "${placeKey}").`);
        }
    }
}

function savePlaceUnique(bot, key, pos) {
    let name = key;
    for (let n = 2; ; n++) {
        const spot = cb.listPlaces(bot).spots[name];
        if (!spot || Math.hypot(spot.x - pos.x, spot.z - pos.z) <= 96) break;
        name = `${key}_${n}`;
    }
    return cb.savePlace(bot, name, pos, 'structure');
}

// Keys in memory that match what someone asked about ("iron" -> iron_ore, "wood" -> every *_log, "desert" -> biome:desert).
export function matchKeys(bot, text) {
    const data = load(bot).data;
    const c = classify(text);
    if (c.kind === 'structure') return [`structure:${c.key}`];
    const t = c.key, single = t.replace(/(es|s)$/, '');
    const wanted = new Set([t, single, `${t}_ore`, `${single}_ore`, `${t}_log`, `biome:${t}`, `biome:${single}`]);
    if (/^(wood|log|tree)s?$/.test(t)) for (const w of WOODS) wanted.add(`${w}_log`);
    if (t === 'lapis_lazuli' || t === 'lapis') wanted.add('lapis_ore');
    return Object.keys(data).filter(k => wanted.has(k));
}

export function sightings(bot, text, limit = 3) {
    const data = load(bot).data;
    const p = bot.entity.position;
    return matchKeys(bot, text).flatMap(k => data[k].map(e => ({ ...e, key: k })))
        .sort((a, b) => Math.hypot(a.x - p.x, a.z - p.z) - Math.hypot(b.x - p.x, b.z - p.z)).slice(0, limit);
}

function direction(dx, dz) {
    const dirs = ['east', 'south-east', 'south', 'south-west', 'west', 'north-west', 'north', 'north-east'];
    return dirs[(Math.round(Math.atan2(dz, dx) / (Math.PI / 4)) + 8) % 8];
}
function ago(t) {
    const min = Math.round((Date.now() - t) / 60000);
    if (min < 2) return 'just now';
    if (min < 90) return `${min} minutes ago`;
    const h = Math.round(min / 60);
    return h < 36 ? `${h} hours ago` : `${Math.round(h / 24)} days ago`;
}

export function describeSightings(bot, text) {
    const hits = sightings(bot, text);
    if (!hits.length) return `I don't remember seeing any ${text}.`;
    const p = bot.entity.position;
    return `I've seen ${text}: ` + hits.map(h => {
        const d = Math.round(Math.hypot(h.x - p.x, h.z - p.z));
        const what = h.key.replace(/^(biome|structure):/, '').replace(/_/g, ' ');
        return `${h.n > 1 && !h.key.includes(':') ? `${h.n} ` : ''}${what} at ${h.x}, ${h.y}, ${h.z} (${d < 8 ? 'right here' : `${d} blocks ${direction(h.x - p.x, h.z - p.z)}`}, ${ago(h.t)})`;
    }).join('; ') + '.';
}

export function summary(bot) {
    const data = load(bot).data;
    const groups = { structures: [], biomes: [], mobs: [], resources: [] };
    for (const k of Object.keys(data)) {
        if (k.startsWith('structure:')) groups.structures.push(k.slice(10));
        else if (k.startsWith('biome:')) groups.biomes.push(k.slice(6));
        else if (NOTABLE_MOBS.includes(k)) groups.mobs.push(k);
        else groups.resources.push(k);
    }
    const parts = Object.entries(groups).filter(([, v]) => v.length).map(([g, v]) => `${g}: ${v.map(x => x.replace(/_/g, ' ')).join(', ')}`);
    return parts.length ? `Things I remember seeing (ask where for details). ${parts.join('. ')}.` : 'I haven\'t noted anything yet.';
}

// Look around every 10 seconds, whatever else the bot is doing.
export function startSeenRecorder(bot) {
    if (bot._cbSeenTimer) return;
    bot._cbSeenTimer = setInterval(() => { try { lookAround(bot); } catch (e) { /* never break the bot */ } }, 10000);
    bot._cbSeenSaver = setInterval(() => { try { save(bot); } catch (e) { /* ignore */ } }, 60000);
    bot.once('end', () => { clearInterval(bot._cbSeenTimer); clearInterval(bot._cbSeenSaver); try { save(bot); } catch (e) { /* ignore */ } });
}

// ---------------------------------------------------------------- hooks for the planner

// exploreFor: go back to the nearest remembered spot first (within 800 blocks).
cb.ops.recall = async (bot, name, tryFind) => {
    const blocks = cb.blockSourcesFor(name) || [];
    const keys = new Set([name, memKey(name), `structure:${name}`, `biome:${name}`, ...blocks.map(memKey)]);
    const data = load(bot).data;
    const p = bot.entity.position;
    const spots = [...keys].flatMap(k => (data[k] || []).map(e => ({ ...e, key: k })))
        .map(e => ({ ...e, d: Math.hypot(e.x - p.x, e.z - p.z) })).filter(e => e.d > 24 && e.d < 800)
        .sort((a, b) => a.d - b.d).slice(0, 2);
    for (const spot of spots) {
        if (bot.interrupt_code) return false;
        log(bot, `I saw ${spot.key.replace(/_/g, ' ')} at ${spot.x}, ${spot.y}, ${spot.z} (${Math.round(spot.d)} blocks away). Going there.`);
        await travelTo(bot, spot.x, spot.z, { label: `the ${spot.key.replace(/_/g, ' ')}`, arriveWithin: 8 });
        if (Math.abs(bot.entity.position.y - spot.y) > 12) await cb.goalWithTimeout(bot, new pf.goals.GoalNear(spot.x, spot.y, spot.z, 4), 90);
        if (tryFind()) return true;
        forget(bot, spot.key, spot); // gone (mined, or the animals wandered off)
    }
    return false;
};

// exploreStep on the surface: toward a biome where the thing is common, if one is in view;
// otherwise keep one heading so we don't walk in circles.
cb.ops.pickHeading = (bot, name) => {
    const key = memKey(String(name).replace(/^raw_(\w+)$/, '$1_ore'));
    const biomes = BIOMES_FOR[key] || BIOMES_FOR[name];
    const p = bot.entity.position.floored();
    if (biomes) {
        const here = biomeAt(bot, p);
        if (!biomes.includes(here)) {
            let best = null;
            for (let dx = -96; dx <= 96; dx += 16) for (let dz = -96; dz <= 96; dz += 16) {
                const b = biomeAt(bot, p.offset(dx, 0, dz));
                if (!biomes.includes(b)) continue;
                const d = Math.hypot(dx, dz);
                if (!best || d < best.d) best = { d, dx, dz, b };
            }
            if (best) { bot._cbHeading = Math.atan2(best.dz, best.dx); return { dx: best.dx / best.d, dz: best.dz / best.d, why: `${direction(best.dx, best.dz)} toward the ${best.b.replace(/_/g, ' ')}` }; }
            // a biome we passed earlier?
            const seen = biomes.flatMap(b => (load(bot).data[`biome:${b}`] || []).map(e => ({ ...e, b })))
                .map(e => ({ ...e, d: Math.hypot(e.x - p.x, e.z - p.z) })).filter(e => e.d > 48 && e.d < 1000).sort((a, b) => a.d - b.d)[0];
            if (seen) { bot._cbHeading = Math.atan2(seen.z - p.z, seen.x - p.x); return { dx: (seen.x - p.x) / seen.d, dz: (seen.z - p.z) / seen.d, why: `${direction(seen.x - p.x, seen.z - p.z)} toward the ${seen.b.replace(/_/g, ' ')} I saw earlier` }; }
        }
    }
    if (bot._cbHeading === undefined) bot._cbHeading = Math.random() * 2 * Math.PI;
    const dx = Math.cos(bot._cbHeading), dz = Math.sin(bot._cbHeading);
    return { dx, dz, why: direction(dx, dz) };
};

// ---------------------------------------------------------------- finding structures and biomes on foot

export async function findStructure(bot, text) {
    const c = classify(text);
    if (c.kind === 'unsupported') { log(bot, UNSUPPORTED[c.key]); return false; }
    const label = c.key.replace(/_/g, ' ');
    if (c.kind === 'other') return findBiome(bot, c.key);
    const key = c.key;
    const check = () => {
        lookAround(bot);
        return detectStructures(bot)[key] || null;
    };
    let at = check();
    if (!at) {
        const found = await cb.exploreFor(bot, key, new Map(), () => !!check(), UNDERGROUND.has(key) ? 8 : 10);
        at = found ? check() : null;
    }
    if (!at) {
        log(bot, `I didn't find a ${label}. ${BIOMES_FOR[key] ? `They're in ${BIOMES_FOR[key].slice(0, 4).join(', ').replace(/_/g, ' ')} biomes; ` : ''}I can keep looking if you send me again.`);
        return false;
    }
    await travelTo(bot, at.x, at.z, { label: `the ${label}`, arriveWithin: 6 });
    const name = savePlaceUnique(bot, key, at);
    log(bot, `Found a ${label} at ${at.x}, ${at.y}, ${at.z}. Saved it as "${name}".`);
    return true;
}

async function findBiome(bot, biome) {
    if (!bot.registry.biomesByName?.[biome]) { log(bot, `I don't know a structure or biome called ${biome.replace(/_/g, ' ')}.`); return false; }
    BIOMES_FOR[biome] = BIOMES_FOR[biome] || [biome];
    const inView = () => {
        const p = bot.entity.position.floored();
        if (biomeAt(bot, p) === biome) return p;
        for (let r = 16; r <= 96; r += 16) for (let dx = -r; dx <= r; dx += 16) for (let dz = -r; dz <= r; dz += 16) {
            if (Math.max(Math.abs(dx), Math.abs(dz)) !== r) continue;
            if (biomeAt(bot, p.offset(dx, 0, dz)) === biome) return p.offset(dx, 0, dz);
        }
        return null;
    };
    let at = inView();
    if (!at) {
        const found = await cb.exploreFor(bot, biome, new Map(), () => !!inView(), 10);
        at = found ? inView() : null;
    }
    if (!at) { log(bot, `I didn't find a ${biome.replace(/_/g, ' ')} yet.`); return false; }
    await travelTo(bot, at.x, at.z, { label: `the ${biome.replace(/_/g, ' ')}`, arriveWithin: 4 });
    remember(bot, `biome:${biome}`, bot.entity.position);
    const name = cb.savePlace(bot, biome, bot.entity.position, 'biome');
    log(bot, `I'm in the ${biome.replace(/_/g, ' ')}. Saved it as "${name}".`);
    return true;
}
