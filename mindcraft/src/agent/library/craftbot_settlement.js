// CraftBots: help the Settlements plugin's villagers.
// Reads the plugin's own /settle commands (CraftBot is op), then fills unfinished
// orders and keeps spare tools in the settlement's storage so workers can restock.
import Vec3 from 'vec3';
import pf from 'mineflayer-pathfinder';
import * as skills from './skills.js';
import * as cb from './craftbot_skills.js';

const log = (bot, msg) => skills.log(bot, msg);
const SPARE_TOOLS = ['axe', 'pickaxe', 'hoe', 'shovel'];
const TOOL_KINDS = SPARE_TOOLS;
const TIERS = ['wooden', 'stone', 'iron', 'golden', 'diamond', 'netherite'];

// Send a command and collect the server's reply lines for a moment.
export async function settleCommand(bot, command, waitMs = 1500) {
    return cb.serverCommand(bot, command, { waitMs });
}

const itemName = (pretty) => pretty.trim().toLowerCase().replace(/ /g, '_');

export async function listSettlements(bot) {
    const out = [];
    for (const l of await settleCommand(bot, '/settle list')) {
        const m = l.match(/^(\S+) \(([^,]+), center (-?\d+) (-?\d+),/);
        if (m) out.push({ name: m[1], world: m[2], x: +m[3], z: +m[4] });
    }
    return out;
}

// "" / "any" / an unknown name -> the settlement closest to the bot.
export async function resolveSettlement(bot, name) {
    const all = await listSettlements(bot);
    if (!all.length) return null;
    const exact = all.find(s => name && s.name.toLowerCase() === String(name).toLowerCase());
    if (exact) return exact;
    const p = bot.entity.position;
    return all.sort((a, b) => Math.hypot(a.x - p.x, a.z - p.z) - Math.hypot(b.x - p.x, b.z - p.z))[0];
}

export async function readSettlement(bot, name) {
    const info = { name, storages: [], workers: [], orders: [], stock: {}, buildings: [], housing: null };
    for (const l of await settleCommand(bot, `/settle info ${name}`)) {
        let m = l.match(/^Storage (\S+): (-?\d+) (-?\d+) (-?\d+)/);
        if (m) { info.storages.push({ name: m[1], pos: new Vec3(+m[2], +m[3], +m[4]) }); continue; }
        // "Building main (warehouse): x y z to x y z - <contents>[, zone: z]" (Settlements 0.7.0+)
        m = l.match(/^Building (\S+) \((\w+)\): (-?\d+) (-?\d+) (-?\d+) to (-?\d+) (-?\d+) (-?\d+)/);
        if (m) {
            const n = m.slice(3, 9).map(Number);
            info.buildings.push({ name: m[1], type: m[2], min: new Vec3(Math.min(n[0], n[3]), Math.min(n[1], n[4]), Math.min(n[2], n[5])),
                max: new Vec3(Math.max(n[0], n[3]), Math.max(n[1], n[4]), Math.max(n[2], n[5])) });
            continue;
        }
        m = l.match(/^Housing: (.+)$/);
        if (m) { info.housing = m[1]; continue; }
        m = l.match(/^Worker (\S+) - ([^,(]+)/);
        if (m) {
            // "Worker W2 - Idle, wants: axe, hoe" (wants is always last; Settlements 0.6.1+)
            const w = l.match(/, wants: (.+)$/);
            const wants = w ? w[1].split(',').map(x => x.trim()).filter(x => TOOL_KINDS.includes(x)) : [];
            info.workers.push({ name: m[1], state: m[2].trim(), stopped: /\(stopped\)/.test(l), wants, wantsAnything: !!w && !wants.length });
        }
    }
    for (const l of await settleCommand(bot, `/settle orders ${name}`)) {
        const m = l.match(/^([a-z0-9 ]+): (\d+) \/ (\d+)/);
        if (m) info.orders.push({ item: itemName(m[1]), have: +m[2], want: +m[3] });
    }
    info.sites = [];
    for (const l of await settleCommand(bot, `/settle sites ${name}`)) {
        let m = l.match(/^#(\d+) (\S+) at (-?\d+) (-?\d+) (-?\d+).*?: (\d+)% built/);
        if (m) { info.sites.push({ id: +m[1], blueprint: m[2], pos: new Vec3(+m[3], +m[4], +m[5]), pct: +m[6], missing: {} }); continue; }
        m = l.match(/^Missing from storage: (.+)$/);
        if (m && info.sites.length) {
            for (const part of m[1].split(',')) {
                const mm = part.trim().match(/^(\d+) ([a-z0-9 ]+)$/);
                if (mm) info.sites[info.sites.length - 1].missing[itemName(mm[2])] = +mm[1];
            }
        }
    }
    for (const l of await settleCommand(bot, `/settle stock ${name}`)) {
        const m = l.match(/^(\d+) x ([a-z0-9 ]+)$/);
        if (m) info.stock[itemName(m[2])] = +m[1];
    }
    return info;
}

export function describeSettlement(info) {
    const parts = [`Settlement ${info.name}: ${info.storages.length} storage chest(s), ${info.workers.length} worker(s).`];
    if (info.buildings.length) parts.push('Buildings: ' + info.buildings.map(b => `${b.name} (${b.type})`).join(', ') + '.');
    if (info.housing) parts.push(`Housing: ${info.housing}.`);
    if (info.workers.length) parts.push('Workers: ' + info.workers.map(w => `${w.name} (${w.state}${w.stopped ? ', stopped' : ''})`).join(', ') + '.');
    const open = info.orders.filter(o => o.have < o.want);
    parts.push(open.length ? 'Unfinished orders: ' + open.map(o => `${o.item} ${o.have}/${o.want}`).join(', ') + '.' : 'No unfinished orders.');
    for (const st of info.sites || []) {
        const miss = Object.entries(st.missing).map(([k, v]) => `${v} ${k}`);
        parts.push(`Building site #${st.id} (${st.blueprint}) is ${st.pct}% built${miss.length ? `, storage is missing ${miss.join(', ')}` : ''}.`);
    }
    const wants = info.workers.filter(w => w.wants.length);
    if (wants.length) parts.push('Tools wanted: ' + wants.map(w => `${w.name} wants ${w.wants.map(k => `a${/^[aeiou]/.test(k) ? 'n' : ''} ${k}`).join(' and ')}`).join(', ') + '. I can bring those with !helpSettlement.');
    const jobless = info.workers.filter(w => w.wantsAnything || (!w.wants.length && /needs a tool/i.test(w.state)));
    if (jobless.length) parts.push(`${jobless.map(w => w.name).join(', ')} ${jobless.length > 1 ? 'have' : 'has'} no job item yet; the player decides which job (axe, hoe, pickaxe, shovel, chest, crafting table, furnace or brick).`);
    return parts.join(' ');
}

async function depositInto(bot, storages, item, count) {
    if (count <= 0) return 0;
    const p = bot.entity.position;
    const sorted = [...storages].sort((a, b) => a.pos.distanceTo(p) - b.pos.distanceTo(p));
    let left = count;
    for (const st of sorted) {
        if (left <= 0 || bot.interrupt_code) break;
        try {
            await skills.goToPosition(bot, st.pos.x, st.pos.y, st.pos.z, 2);
            const block = bot.blockAt(st.pos);
            if (!block) continue;
            const win = await bot.openContainer(block);
            const have = bot.inventory.items().filter(i => i.name === item).reduce((a, i) => a + i.count, 0);
            const n = Math.min(left, have);
            if (n > 0) {
                try { await win.deposit(bot.registry.itemsByName[item].id, null, n); left -= n; }
                catch (e) { /* chest full: try the next one */ }
            }
            win.close();
        } catch (e) { /* unreachable: try the next one */ }
    }
    return count - left;
}

const invCount = (bot, item) => bot.inventory.items().filter(i => i.name === item).reduce((a, i) => a + i.count, 0);

// Fill orders (up to `perOrder` items each) and stock spare tools.
export async function helpSettlement(bot, name, perOrder = 64) {
    const found = await resolveSettlement(bot, name);
    if (!found) { log(bot, `There are no settlements on this server yet.`); return false; }
    const info = await readSettlement(bot, found.name);
    log(bot, describeSettlement(info));
    // warehouse chests count as settlement storage too (Settlements 0.7.0+); workers deliver there
    for (const w of info.buildings.filter(b => b.type === 'warehouse')) {
        await skills.goToPosition(bot, (w.min.x + w.max.x) / 2, w.min.y, (w.min.z + w.max.z) / 2, 4).catch(() => {});
        const ids = ['chest', 'trapped_chest', 'barrel'].map(n => bot.registry.blocksByName[n].id);
        for (const p of bot.findBlocks({ matching: ids, maxDistance: 48, count: 64 })) {
            if (p.x < w.min.x || p.x > w.max.x || p.y < w.min.y || p.y > w.max.y || p.z < w.min.z || p.z > w.max.z) continue;
            if (!info.storages.some(st => st.pos.equals(p))) info.storages.push({ name: `${w.name} warehouse`, pos: p });
        }
    }
    if (!info.storages.length) { log(bot, `${found.name} has no storage chest or warehouse, so I have nowhere to deliver.`); return false; }
    bot._cbExcludeChests = new Set(info.storages.map(s => s.pos.toString()));
    const done = [];
    try {
        for (const o of info.orders.filter(o => o.have < o.want)) {
            if (bot.interrupt_code) return false;
            if (!bot.registry.itemsByName[o.item]) continue;
            const amount = Math.min(o.want - o.have, perOrder);
            const target = invCount(bot, o.item) + amount;
            const { ok } = await cb.obtainFlexible(bot, o.item, target);
            const give = Math.min(amount, invCount(bot, o.item));
            const put = await depositInto(bot, info.storages, o.item, give);
            if (put) done.push(`${put} ${o.item}`);
            if (!ok && !put) log(bot, `I couldn't get any ${o.item} for the order.`);
        }
        // building sites: bring what storage is missing (all sites added up)
        const siteNeeds = {};
        for (const st of info.sites || []) for (const [k, v] of Object.entries(st.missing)) siteNeeds[k] = (siteNeeds[k] || 0) + v;
        for (const [item, need] of Object.entries(siteNeeds)) {
            if (bot.interrupt_code) return false;
            if (!bot.registry.itemsByName[item]) continue;
            const amount = Math.min(need, perOrder);
            const { ok } = await cb.obtainFlexible(bot, item, invCount(bot, item) + amount);
            const put = await depositInto(bot, info.storages, item, Math.min(amount, invCount(bot, item)));
            if (put) done.push(`${put} ${item} for building`);
            if (!ok && !put) log(bot, `I couldn't get any ${item} for the building site.`);
        }
        // workers asking for a tool: bring one and hand it over (/worker equip, Settlements 0.6.1+)
        for (const w of info.workers.filter(w => w.wants.length)) {
            for (const kind of w.wants) {
                if (bot.interrupt_code) return false;
                const gave = await giveWorkerTool(bot, w, kind, found);
                if (gave) done.push(`${gave} to ${w.name}`);
            }
        }
        // spare tools: one stone tool of each kind the storage has none of (any tier)
        if (info.workers.length) {
            for (const kind of SPARE_TOOLS) {
                if (bot.interrupt_code) return false;
                if (TIERS.some(t => info.stock[`${t}_${kind}`] > 0)) continue;
                const tool = `stone_${kind}`;
                const target = invCount(bot, tool) + 1;
                const { ok } = await cb.obtainFlexible(bot, tool, target);
                if (ok && await depositInto(bot, info.storages, tool, 1)) done.push(`spare ${tool}`);
            }
        }
    } finally {
        bot._cbExcludeChests = null;
    }
    log(bot, done.length ? `Delivered to ${found.name}: ${done.join(', ')}.` : `${found.name} didn't need anything I could bring.`);
    return true;
}

// Place or change an order: the settlement keeps `amount` of `item` in storage (0 cancels).
export async function placeOrder(bot, settlement, item, amount) {
    const found = await resolveSettlement(bot, settlement);
    if (!found) return 'There are no settlements on this server yet.';
    const lines = await settleCommand(bot, `/settle order ${item} ${amount} ${found.name}`);
    return lines.join(' ') || 'No answer from the settlement plugin.';
}

// For the auto-help mode: is there anything worth a trip? Cheap check, no walking.
export async function needsHelp(bot) {
    const all = await listSettlements(bot);
    if (!all.length) return null;
    const p = bot.entity.position;
    const s = all.sort((a, b) => Math.hypot(a.x - p.x, a.z - p.z) - Math.hypot(b.x - p.x, b.z - p.z))[0];
    if (Math.hypot(s.x - p.x, s.z - p.z) > 200) return null; // only help nearby settlements unprompted
    const info = await readSettlement(bot, s.name);
    const open = info.orders.some(o => o.have < o.want);
    const sites = (info.sites || []).some(st => Object.keys(st.missing).length);
    const tools = info.workers.some(w => w.wants.length);
    return open || sites || tools ? s.name : null;
}

const TIER_ORDER = ['iron', 'stone', 'wooden', 'golden', 'diamond', 'netherite']; // keep the best ones for players

function workerEntity(bot, name) {
    return Object.values(bot.entities).find(e => {
        if (e.name !== 'villager') return false;
        let label = '';
        try { label = String(e.getCustomName?.() ?? '').trim(); } catch (err) { /* no name */ }
        return label === name || label.startsWith(`${name} - `);
    }) || null;
}

// Hand a worker the tool it wants: pick one we have (or make a stone one), then giveWorkerItem.
export async function giveWorkerTool(bot, worker, kind, settlement) {
    let tool = TIER_ORDER.map(t => `${t}_${kind}`).find(n => invCount(bot, n) > 0);
    if (!tool) tool = `stone_${kind}`;
    return giveWorkerItem(bot, worker.name, tool, settlement);
}

// Walk up to a worker and give it an item with /worker equip (same as sneak + right-click).
// Any job item works: a tool, chest, crafting_table, furnace or brick.
export async function giveWorkerItem(bot, workerName, item, settlement = null) {
    if (invCount(bot, item) === 0) {
        const { ok } = await cb.obtainFlexible(bot, item, 1);
        if (!ok) { log(bot, `I couldn't get a ${item} for ${workerName}.`); return null; }
    }
    let v = workerEntity(bot, workerName);
    if (!v && settlement) {
        await skills.goToPosition(bot, settlement.x, bot.entity.position.y, settlement.z, 8).catch(() => {});
        v = workerEntity(bot, workerName);
    }
    if (!v) { log(bot, `I can't see ${workerName} to give it a ${item}.`); return null; }
    await cb.goalWithTimeout(bot, new pf.goals.GoalFollow(v, 2), 60);
    await bot.equip(bot.inventory.items().find(i => i.name === item), 'hand');
    const reply = await cb.serverCommand(bot, `/worker equip ${workerName}`, { waitMs: 2000 });
    if (reply.some(l => /must be within|no worker|usage|unknown|not allowed|permission/i.test(l))) {
        log(bot, `${workerName} didn't take the ${item}: ${reply.join(' ')}`);
        return null;
    }
    log(bot, `Gave ${workerName} a ${item}.${reply.length ? ' ' + reply.join(' ') : ''}`);
    return item;
}

export async function giveWorker(bot, workerName, item) {
    const found = await resolveSettlement(bot, '');
    return giveWorkerItem(bot, workerName, item, found);
}
