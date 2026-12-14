// CraftBots: long trips, saved places, scouting for resources and filling in maps.
// (Finding structures on foot is in craftbot_seen.js.)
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
