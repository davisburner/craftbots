// CraftBots: long trips, finding structures and resources, and filling in maps.
import pf from 'mineflayer-pathfinder';
import Vec3 from 'vec3';
import * as skills from './skills.js';
import * as world from './world.js';
import * as cb from './craftbot_skills.js';

const log = (bot, msg) => skills.log(bot, msg);
const MAX_TRIP = 5000; // blocks
// indirection so tests can stand in for the pathfinder
export const ops = { goal: (bot, goal, seconds) => cb.goalWithTimeout(bot, goal, seconds) };

// ---------------------------------------------------------------- long trips

// Walk to x/z in hops the pathfinder can plan (chunks far away aren't loaded yet).
// Detours around obstacles; gives up after several hops without progress.
export async function travelTo(bot, x, z, { label = `${x}, ${z}`, arriveWithin = 6 } = {}) {
    const start = bot.entity.position;
    const total = Math.hypot(x - start.x, z - start.z);
    if (total > MAX_TRIP) {
        log(bot, `${label} is ${Math.round(total)} blocks away, too far for one trip (limit ${MAX_TRIP}).`);
        return false;
    }
    if (total > 64) log(bot, `Heading to ${label}, ${Math.round(total)} blocks away.`);
    let fails = 0, lastReport = total;
    while (!bot.interrupt_code) {
        const p = bot.entity.position;
        const left = Math.hypot(x - p.x, z - p.z);
        if (left <= arriveWithin) return true;
        if (lastReport - left >= 250) { lastReport = left; log(bot, `${Math.round(left)} blocks to go.`); }
        const step = Math.min(48, left);
        let angle = Math.atan2(z - p.z, x - p.x);
        if (fails) angle += (fails % 2 ? 1 : -1) * Math.PI / 3 * Math.ceil(fails / 2); // detour left/right
        const hx = Math.floor(p.x + Math.cos(angle) * (fails ? 24 : step));
        const hz = Math.floor(p.z + Math.sin(angle) * (fails ? 24 : step));
        const near = step < 48 && !fails ? arriveWithin - 1 : 3;
        await ops.goal(bot, new pf.goals.GoalNearXZ(hx, hz, Math.max(1, near)), 60);
        const after = bot.entity.position;
        const progress = left - Math.hypot(x - after.x, z - after.z);
        if (progress >= 6 || (fails && after.distanceTo(p) >= 8)) fails = progress >= 6 ? 0 : fails;
        else fails++;
        if (fails >= 6) {
            log(bot, `I can't find a way to ${label} from here (${Math.round(left)} blocks left, at ${Math.floor(after.x)}, ${Math.floor(after.y)}, ${Math.floor(after.z)}).`);
            return false;
        }
    }
    return false;
}

export async function goToPlace(bot, name) {
    const spot = cb.getPlace(bot, name);
    if (!spot) { log(bot, `I don't know a place called ${name}. Places I know: ${placeNames(bot)}.`); return false; }
    const ok = await travelTo(bot, spot.x, spot.z, { label: name, arriveWithin: 4 });
    if (ok) {
        await ops.goal(bot, new pf.goals.GoalNear(spot.x, spot.y, spot.z, 2), 30);
        log(bot, `I'm at ${name}.`);
    }
    return ok;
}

export function placeNames(bot) {
    const { home, spots } = cb.listPlaces(bot);
    const names = Object.entries(spots).map(([k, v]) => `${k} (${v.x}, ${v.y}, ${v.z})`);
    if (home) names.unshift(`home (${home.x}, ${home.y}, ${home.z})`);
    return names.length ? names.join(', ') : 'none yet';
}

// ---------------------------------------------------------------- structures and biomes

// Friendly names -> /locate ids. Tags (#) cover every variant; the ids after them are fallbacks.
export const STRUCTURES = {
    village: ['#minecraft:village', 'minecraft:village_plains', 'minecraft:village_desert', 'minecraft:village_savanna', 'minecraft:village_taiga', 'minecraft:village_snowy'],
    desert_temple: ['minecraft:desert_pyramid'],
    jungle_temple: ['minecraft:jungle_pyramid'],
    witch_hut: ['minecraft:swamp_hut'],
    igloo: ['minecraft:igloo'],
    pillager_outpost: ['minecraft:pillager_outpost'],
    shipwreck: ['#minecraft:shipwreck', 'minecraft:shipwreck', 'minecraft:shipwreck_beached'],
    ocean_ruin: ['#minecraft:ocean_ruin', 'minecraft:ocean_ruin_cold', 'minecraft:ocean_ruin_warm'],
    ocean_monument: ['minecraft:monument'],
    woodland_mansion: ['minecraft:mansion'],
    mineshaft: ['#minecraft:mineshaft', 'minecraft:mineshaft', 'minecraft:mineshaft_mesa'],
    stronghold: ['minecraft:stronghold'],
    ruined_portal: ['#minecraft:ruined_portal', 'minecraft:ruined_portal'],
    ancient_city: ['minecraft:ancient_city'],
    trail_ruins: ['minecraft:trail_ruins'],
    trial_chambers: ['minecraft:trial_chambers'],
    buried_treasure: ['minecraft:buried_treasure'],
};
const ALIASES = {
    desert_pyramid: 'desert_temple', pyramid: 'desert_temple', temple: 'desert_temple',
    jungle_pyramid: 'jungle_temple', swamp_hut: 'witch_hut', outpost: 'pillager_outpost',
    monument: 'ocean_monument', mansion: 'woodland_mansion', portal: 'ruined_portal',
    trial_chamber: 'trial_chambers', trail_ruin: 'trail_ruins', ruin: 'trail_ruins', treasure: 'buried_treasure', city: 'ancient_city', ruins: 'trail_ruins',
};

export function normalizePlaceType(text) {
    const t = String(text || '').toLowerCase().replace(/^minecraft:/, '').replace(/^((a|an|the|nearest|closest)\s+)+/, '')
        .replace(/[^a-z_ ]/g, '').trim().replace(/\s+/g, '_');
    for (const c of [t, t.replace(/s$/, ''), t.replace(/_ruin$/, '_ruins')]) {
        if (STRUCTURES[c]) return { kind: 'structure', key: c };
        if (ALIASES[c]) return { kind: 'structure', key: ALIASES[c] };
    }
    if (/_villages?$/.test(t)) return { kind: 'structure', key: 'village' };
    return { kind: 'biome', key: t }; // desert, plains, cherry_grove, ...
}

const LOCATE_DONE = /nearest|could not find|no structure|no biome|unknown|incorrect|invalid|not find/i;

// Returns { x, y?, z, distance } or null. Needs op (CraftBot is op on Davis's servers).
export async function locate(bot, placeText) {
    const { kind, key } = normalizePlaceType(placeText);
    const ids = kind === 'structure' ? STRUCTURES[key] : [`minecraft:${key}`];
    let best = null, lastReply = '';
    for (const id of ids) {
        const lines = await cb.serverCommand(bot, `/locate ${kind} ${id}`, { waitMs: 12000, until: LOCATE_DONE });
        const hit = parseLocate(lines);
        lastReply = lines.find(l => LOCATE_DONE.test(l)) || lines[0] || lastReply;
        if (hit && (!best || hit.distance < best.distance)) best = hit;
        if (hit && id.startsWith('#')) break; // the tag already picked the nearest variant
    }
    if (!best) {
        if (/unknown|incorrect|permission|not allowed/i.test(lastReply) || !lastReply) {
            log(bot, `I couldn't look up ${key.replace(/_/g, ' ')}${lastReply ? `: ${lastReply}` : ' (no answer; /locate needs me to be op)'}.`);
        } else {
            log(bot, `There's no ${key.replace(/_/g, ' ')} anywhere near.`);
        }
        return null;
    }
    return { ...best, kind, key };
}

export function parseLocate(lines) {
    for (const l of lines) {
        const m = l.match(/\[(-?\d+),\s*(~|-?\d+),\s*(-?\d+)\][^(]*\((\d+) blocks? away\)/);
        if (m) return { x: +m[1], y: m[2] === '~' ? null : +m[2], z: +m[3], distance: +m[4] };
    }
    return null;
}

export async function findStructure(bot, placeText, travel = true) {
    const found = await locate(bot, placeText);
    if (!found) return false;
    const name = found.key;
    const label = name.replace(/_/g, ' ');
    // reuse the saved name if it's the same spot, otherwise village_2, village_3...
    let key = name;
    for (let n = 2; ; n++) {
        const spot = cb.listPlaces(bot).spots[key];
        if (!spot || Math.hypot(spot.x - found.x, spot.z - found.z) <= 96) break;
        key = `${name}_${n}`;
    }
    const surfaceY = found.y ?? Math.floor(bot.entity.position.y);
    cb.savePlace(bot, key, new Vec3(found.x, surfaceY, found.z), found.kind);
    log(bot, `The nearest ${label} is at ${found.x}, ${found.z}, ${found.distance} blocks away. Saved it as "${key}".`);
    if (!travel) return true;
    const ok = await travelTo(bot, found.x, found.z, { label: `the ${label}`, arriveWithin: found.kind === 'structure' ? 12 : 4 });
    if (ok) {
        const p = bot.entity.position;
        cb.savePlace(bot, key, p, found.kind); // now with the real height
        log(bot, `I made it to the ${label} at ${Math.floor(p.x)}, ${Math.floor(p.y)}, ${Math.floor(p.z)}.`);
    }
    return ok;
}

// ---------------------------------------------------------------- resources

// Look for a block (an ore, sand, a tree...) without mining it: report where it is and remember it.
export async function scoutBlock(bot, blockName) {
    const names = [blockName];
    if (blockName.endsWith('_ore') && !blockName.startsWith('deepslate_')) names.push(`deepslate_${blockName}`);
    if (blockName === 'log') names.splice(0, 1, ...Object.keys(bot.registry.blocksByName).filter(n => n.endsWith('_log') && !n.startsWith('stripped')));
    const valid = names.filter(n => bot.registry.blocksByName[n]);
    if (!valid.length) { log(bot, `${blockName} isn't a block I know.`); return null; }
    const look = () => {
        for (const n of valid) {
            const b = world.getNearestBlock(bot, n, 64);
            if (b) return b;
        }
        return null;
    };
    let block = look();
    if (!block) {
        const found = await cb.exploreFor(bot, valid[0], new Map(), () => !!look());
        block = found ? look() : null;
    }
    if (!block) return null;
    const key = cb.savePlace(bot, blockName, block.position, 'resource');
    log(bot, `Found ${block.name} at ${block.position.x}, ${block.position.y}, ${block.position.z}. Saved it as "${key}".`);
    return block;
}

// ---------------------------------------------------------------- maps

// Make (or reuse) a map, hold it and walk the area it covers so it fills in, then hand it over.
export async function fillMap(bot, playerName = null) {
    let filled = bot.inventory.items().find(i => i.name === 'filled_map');
    const job = bot._cbMapJob;
    if (!filled || !job) {
        if (!bot.inventory.items().some(i => i.name === 'map')) {
            log(bot, 'Making an empty map first (8 paper around a compass).');
            const { ok } = await cb.obtainFlexible(bot, 'map', 1);
            if (!ok) { log(bot, 'I couldn\'t make a map.'); return false; }
        }
        await bot.equip(bot.inventory.items().find(i => i.name === 'map'), 'hand');
        bot.activateItem();
        await bot.waitForTicks(10);
        filled = bot.inventory.items().find(i => i.name === 'filled_map');
        if (!filled) { log(bot, 'The map didn\'t start. Try again in a moment.'); return false; }
        // a zoomed-in (level 0) map covers the 128 x 128 square that contains us
        const p = bot.entity.position;
        const cx = Math.floor((p.x + 64) / 128) * 128, cz = Math.floor((p.z + 64) / 128) * 128;
        bot._cbMapJob = { cx, cz, lane: 0 };
        log(bot, `Started a map of ${cx - 64}..${cx + 63}, ${cz - 64}..${cz + 63}. Walking it now.`);
    }
    const m = bot._cbMapJob;
    const lanes = [-48, -16, 16, 48];
    for (; m.lane < lanes.length; m.lane++) {
        if (bot.interrupt_code) return false;
        const z = m.cz + lanes[m.lane];
        const [x0, x1] = m.lane % 2 ? [m.cx + 56, m.cx - 56] : [m.cx - 56, m.cx + 56];
        for (const x of [x0, Math.round((x0 + x1) / 2), x1]) {
            if (bot.interrupt_code) return false;
            const map = bot.inventory.items().find(i => i.name === 'filled_map');
            if (map) await bot.equip(map, 'hand').catch(() => {}); // the map only fills while held
            await travelTo(bot, x, z, { label: 'the next part of the map', arriveWithin: 6 });
        }
        log(bot, `Map ${m.lane + 1}/${lanes.length} done.`);
    }
    bot._cbMapJob = null;
    if (playerName && bot.players[playerName]?.entity) {
        log(bot, `Map filled in. Bringing it to ${playerName}.`);
        await skills.giveToPlayer(bot, 'filled_map', playerName, 1);
    } else {
        log(bot, 'Map filled in. It\'s in my inventory.');
    }
    return true;
}
