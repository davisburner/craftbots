// CraftBots storage commands: deterministic chest-room management.
// The model only has to pick the command; the walking, scanning and sorting is plain code.
//
//   !setStorage            remember where the storage room is (stand in the middle of it)
//   !depositAll            put everything except tools, armor and food into matching chests
//   !fetch("item", n)      search every chest in the storage room, not just the nearest
//   !sortStorage           consolidate each item type into one chest
//   !stockReport           totals of everything stored, and what is below target
import fs from 'fs';
import path from 'path';
import Vec3 from 'vec3';
import * as skills from '../library/skills.js';

const STORAGE_PLACE = 'storage';
const STORAGE_RADIUS = 12;
const CONTAINER_NAMES = ['chest', 'trapped_chest', 'barrel'];
const TARGETS_FILE = path.resolve('storage_targets.json');
const KEEP_PATTERN = /(_pickaxe|_axe|_shovel|_hoe|_sword|_helmet|_chestplate|_leggings|_boots|^shield$|^bow$|^crossbow$|^trident$|^shears$|^flint_and_steel$|^fishing_rod$|^torch$)/;

const log = (bot, msg) => skills.log(bot, msg);

function asAction(label, fn) {
    return async function (agent, ...args) {
        const result = await agent.actions.runAction(`action:${label}`, async () => {
            await fn(agent, ...args);
        }, { timeout: 15, resume: false });
        if (result.interrupted && !result.timedout) return;
        return result.message;
    };
}

function storageCenter(agent) {
    const pos = agent.memory_bank.recallPlace(STORAGE_PLACE);
    return pos ? new Vec3(pos[0], pos[1], pos[2]) : null;
}

function isKept(bot, name) {
    return KEEP_PATTERN.test(name) || Boolean(bot.registry.foodsByName?.[name]);
}

// ---- finding containers (one entry per double chest) ----
const CLOCKWISE = { north: 'east', east: 'south', south: 'west', west: 'north' };
const COUNTER_CLOCKWISE = { north: 'west', west: 'south', south: 'east', east: 'north' };
const OFFSET = { north: [0, 0, -1], south: [0, 0, 1], east: [1, 0, 0], west: [-1, 0, 0] };
const posKey = p => `${p.x},${p.y},${p.z}`;

function containerKey(block) {
    const props = block.getProperties ? block.getProperties() : {};
    if (!block.name.includes('chest') || !props.type || props.type === 'single' || !props.facing) return posKey(block.position);
    const dir = props.type === 'left' ? CLOCKWISE[props.facing] : COUNTER_CLOCKWISE[props.facing];
    const [dx, dy, dz] = OFFSET[dir] || [0, 0, 0];
    const partner = block.position.offset(dx, dy, dz);
    return [posKey(block.position), posKey(partner)].sort()[0];
}

function findContainers(bot, center) {
    const ids = CONTAINER_NAMES.map(n => bot.registry.blocksByName[n]?.id).filter(id => id !== undefined);
    const positions = bot.findBlocks({ matching: ids, maxDistance: STORAGE_RADIUS + bot.entity.position.distanceTo(center), count: 256 })
        .filter(p => p.distanceTo(center) <= STORAGE_RADIUS);
    const byKey = new Map();
    for (const p of positions) {
        const block = bot.blockAt(p);
        if (!block) continue;
        const key = containerKey(block);
        if (!byKey.has(key)) byKey.set(key, { key, block });
    }
    // visit in a sensible walking order: nearest first from the center
    return [...byKey.values()].sort((a, b) => a.block.position.distanceTo(center) - b.block.position.distanceTo(center));
}

async function openAt(bot, block) {
    const p = block.position;
    await skills.goToPosition(bot, p.x, p.y, p.z, 2);
    if (bot.interrupt_code) throw new Error('interrupted');
    return bot.openContainer(bot.blockAt(p));
}

function snapshot(window) {
    const slots = window.containerItems().map(i => ({ name: i.name, count: i.count, stackSize: i.stackSize }));
    return { slots, freeSlots: window.inventoryStart - slots.length };
}

// Open every container once and record what is inside.
async function scanStorage(agent) {
    const bot = agent.bot;
    const center = storageCenter(agent);
    if (!center) {
        log(bot, 'No storage room set. Stand in the middle of the chests and use !setStorage first.');
        return null;
    }
    await skills.goToPosition(bot, center.x, center.y, center.z, 3);
    const containers = findContainers(bot, center);
    if (!containers.length) {
        log(bot, `No chests or barrels within ${STORAGE_RADIUS} blocks of the storage spot.`);
        return null;
    }
    for (const c of containers) {
        if (bot.interrupt_code) return null;
        try {
            const window = await openAt(bot, c.block);
            Object.assign(c, snapshot(window));
            window.close();
        } catch (err) {
            if (bot.interrupt_code) return null;
            c.slots = null; // unreachable, skip it
        }
    }
    return containers.filter(c => c.slots);
}

function countIn(container, name) {
    return container.slots.filter(s => s.name === name).reduce((n, s) => n + s.count, 0);
}

function roomFor(container, name, stackSize) {
    const partial = container.slots.filter(s => s.name === name).reduce((n, s) => n + (s.stackSize - s.count), 0);
    return partial + container.freeSlots * stackSize;
}

// Decide which container gets how many of each item, then visit each container once.
// Prefers containers that already hold the item (most first), then containers with the fewest item types.
async function depositItems(agent, containers, names) {
    const bot = agent.bot;
    const plan = new Map(); // key -> { container, items: Map(name -> count) }
    const leftovers = [];
    for (const name of names) {
        const items = bot.inventory.items().filter(i => i.name === name);
        if (!items.length) continue;
        let remaining = items.reduce((n, i) => n + i.count, 0);
        const stackSize = items[0].stackSize;
        const holders = containers.filter(c => countIn(c, name) > 0).sort((a, b) => countIn(b, name) - countIn(a, name));
        const others = containers.filter(c => countIn(c, name) === 0 && c.freeSlots > 0)
            .sort((a, b) => new Set(a.slots.map(s => s.name)).size - new Set(b.slots.map(s => s.name)).size);
        for (const c of [...holders, ...others]) {
            if (remaining <= 0) break;
            const amount = Math.min(remaining, roomFor(c, name, stackSize));
            if (amount <= 0) continue;
            remaining -= amount;
            // update the snapshot so later items see the space as used
            let toPlace = amount;
            for (const s of c.slots.filter(s => s.name === name)) {
                const add = Math.min(toPlace, s.stackSize - s.count); s.count += add; toPlace -= add;
            }
            while (toPlace > 0) { const add = Math.min(toPlace, stackSize); c.slots.push({ name, count: add, stackSize }); c.freeSlots--; toPlace -= add; }
            if (!plan.has(c.key)) plan.set(c.key, { container: c, items: new Map() });
            const entry = plan.get(c.key).items;
            entry.set(name, (entry.get(name) || 0) + amount);
        }
        if (remaining > 0) leftovers.push(`${remaining} ${name}`);
    }

    let stored = 0;
    for (const { container, items } of plan.values()) {
        if (bot.interrupt_code) return stored;
        let window;
        try {
            window = await openAt(bot, container.block);
            for (const [name, amount] of items) {
                const have = bot.inventory.items().filter(i => i.name === name).reduce((n, i) => n + i.count, 0);
                const n = Math.min(amount, have);
                if (n <= 0) continue;
                try { await window.deposit(bot.registry.itemsByName[name].id, null, n); stored += n; }
                catch (err) { log(bot, `Could not store all ${name}: ${err.message}`); }
            }
        } catch (err) {
            if (bot.interrupt_code) return stored;
            log(bot, `Could not open a chest at ${posKey(container.block.position)}.`);
        } finally {
            if (window) window.close();
        }
    }
    if (leftovers.length) log(bot, `Storage is full. Still carrying: ${leftovers.join(', ')}.`);
    return stored;
}

// ---- commands ----
export const storageActions = [
    {
        name: '!setStorage',
        description: 'Remember the current location as the storage room. Stand in the middle of the chests first.',
        params: {},
        perform: async function (agent) {
            const pos = agent.bot.entity.position;
            agent.memory_bank.rememberPlace(STORAGE_PLACE, pos.x, pos.y, pos.z);
            const count = findContainers(agent.bot, pos).length;
            return `Storage room saved here. I can see ${count} chest${count === 1 ? '' : 's'} or barrel${count === 1 ? '' : 's'} within ${STORAGE_RADIUS} blocks.`;
        }
    },
    {
        name: '!depositAll',
        description: 'Go to the storage room and put every item (except tools, armor and food) into the chest that already holds that item, or an empty one.',
        params: {},
        perform: asAction('depositAll', async (agent) => {
            const bot = agent.bot;
            const names = [...new Set(bot.inventory.items().map(i => i.name))].filter(n => !isKept(bot, n));
            if (!names.length) { log(bot, 'Nothing to deposit; I only have tools, armor or food.'); return; }
            const containers = await scanStorage(agent);
            if (!containers) return;
            const stored = await depositItems(agent, containers, names);
            log(bot, `Deposited ${stored} items into storage.`);
        })
    },
    {
        name: '!fetch',
        description: 'Search every chest in the storage room for an item and take the given amount. Use this instead of !takeFromChest when items are in storage.',
        params: {
            'item_name': { type: 'ItemName', description: 'The item to fetch.' },
            'num': { type: 'int', description: 'How many to fetch.', domain: [1, Number.MAX_SAFE_INTEGER] }
        },
        perform: asAction('fetch', async (agent, item_name, num) => {
            const bot = agent.bot;
            const containers = await scanStorage(agent);
            if (!containers) return;
            const holders = containers.filter(c => countIn(c, item_name) > 0);
            const total = holders.reduce((n, c) => n + countIn(c, item_name), 0);
            if (!total) { log(bot, `There is no ${item_name} in storage.`); return; }
            let got = 0;
            for (const c of holders) {
                if (got >= num || bot.interrupt_code) break;
                let window;
                try {
                    window = await openAt(bot, c.block);
                    const n = Math.min(num - got, countIn(c, item_name));
                    await window.withdraw(bot.registry.itemsByName[item_name].id, null, n);
                    got += n;
                } catch (err) {
                    if (bot.interrupt_code) break;
                    log(bot, `Stopped taking ${item_name}: ${err.message}`);
                    break;
                } finally {
                    if (window) window.close();
                }
            }
            log(bot, `Fetched ${got} ${item_name}${got < num ? ` (storage only had ${total}, or my inventory is full)` : ''}.`);
        })
    },
    {
        name: '!sortStorage',
        description: 'Tidy the storage room so each item type is kept together in one chest.',
        params: {},
        perform: asAction('sortStorage', async (agent) => {
            const bot = agent.bot;
            let moved = 0;
            for (let round = 0; round < 10; round++) {
                if (bot.interrupt_code) return;
                const containers = await scanStorage(agent);
                if (!containers) return;
                // the home for each item is the chest that holds the most of it
                const home = {};
                for (const c of containers) for (const s of c.slots) {
                    if (!home[s.name] || countIn(c, s.name) > countIn(home[s.name], s.name)) home[s.name] = c;
                }
                const source = containers.find(c => c.slots.some(s => home[s.name] !== c && roomFor(home[s.name], s.name, s.stackSize) > 0));
                if (!source) break;
                const freeSlots = bot.inventory.emptySlotCount() - 1;
                if (freeSlots <= 0) { log(bot, 'My inventory is full; run !depositAll first.'); return; }
                const window = await openAt(bot, source.block);
                const taken = new Set();
                let slotsUsed = 0;
                try {
                    for (const s of source.slots) {
                        if (slotsUsed >= freeSlots) break;
                        if (home[s.name] === source || roomFor(home[s.name], s.name, s.stackSize) <= 0) continue;
                        await window.withdraw(bot.registry.itemsByName[s.name].id, null, s.count);
                        taken.add(s.name); slotsUsed++; moved += s.count;
                    }
                } finally { window.close(); }
                if (!taken.size) break;
                const others = containers.filter(c => c !== source);
                await depositItems(agent, others, [...taken]);
            }
            log(bot, moved ? `Sorted storage, moving ${moved} items.` : 'Storage is already sorted.');
        })
    },
    {
        name: '!stockReport',
        description: 'Count everything in the storage room and report what is running low.',
        params: {},
        perform: asAction('stockReport', async (agent) => {
            const bot = agent.bot;
            const containers = await scanStorage(agent);
            if (!containers) return;
            const totals = {};
            for (const c of containers) for (const s of c.slots) totals[s.name] = (totals[s.name] || 0) + s.count;
            const free = containers.reduce((n, c) => n + c.freeSlots, 0);
            const top = Object.entries(totals).sort((a, b) => b[1] - a[1]).slice(0, 15).map(([n, c]) => `${c} ${n}`);
            log(bot, `Storage has ${containers.length} containers, ${free} empty slots. Most stocked: ${top.join(', ') || 'nothing'}.`);
            if (fs.existsSync(TARGETS_FILE)) {
                const targets = JSON.parse(fs.readFileSync(TARGETS_FILE, 'utf8'));
                const low = Object.entries(targets).filter(([n, min]) => (totals[n] || 0) < min).map(([n, min]) => `${n} (${totals[n] || 0}/${min})`);
                log(bot, low.length ? `Running low: ${low.join(', ')}.` : 'Everything is at or above target.');
            }
        })
    }
];
