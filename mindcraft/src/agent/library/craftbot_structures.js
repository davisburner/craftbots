// CraftBots: build vanilla structures (e.g. a plains village house) from the game's own templates.
// Templates are read at runtime from a Minecraft/Paper jar on this PC, so no Mojang files are copied into the repo.
import fs from 'fs';
import path from 'path';
import zlib from 'zlib';
import os from 'os';
import nbt from 'prismarine-nbt';
import pf from 'mineflayer-pathfinder';
import Vec3 from 'vec3';
import * as skills from './skills.js';
import * as cb from './craftbot_skills.js';

const log = (bot, msg) => skills.log(bot, msg);

// ---- tiny zip reader (jar files are zips) ----
function readZipEntry(zipPath, entryName) {
    const buf = fs.readFileSync(zipPath);
    let eocd = -1;
    for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) {
        if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
    }
    if (eocd < 0) throw new Error('not a zip file');
    const entries = buf.readUInt16LE(eocd + 10);
    let p = buf.readUInt32LE(eocd + 16);
    for (let i = 0; i < entries; i++) {
        const method = buf.readUInt16LE(p + 10);
        const compSize = buf.readUInt32LE(p + 20);
        const nameLen = buf.readUInt16LE(p + 28), extraLen = buf.readUInt16LE(p + 30), commentLen = buf.readUInt16LE(p + 32);
        const localOffset = buf.readUInt32LE(p + 42);
        const name = buf.toString('utf8', p + 46, p + 46 + nameLen);
        if (name === entryName) {
            const lNameLen = buf.readUInt16LE(localOffset + 26), lExtraLen = buf.readUInt16LE(localOffset + 28);
            const start = localOffset + 30 + lNameLen + lExtraLen;
            const data = buf.subarray(start, start + compSize);
            return method === 0 ? Buffer.from(data) : zlib.inflateRawSync(data);
        }
        p += 46 + nameLen + extraLen + commentLen;
    }
    return null;
}

function candidateJars(version) {
    const list = [];
    if (process.env.CRAFTBOT_STRUCTURE_JAR) list.push(process.env.CRAFTBOT_STRUCTURE_JAR);
    // local Paper test server next to this folder (CraftBots/settlements/run)
    const runDir = path.resolve('..', 'settlements', 'run', 'versions');
    if (fs.existsSync(runDir)) for (const v of fs.readdirSync(runDir)) {
        const dir = path.join(runDir, v);
        try { for (const f of fs.readdirSync(dir)) if (f.endsWith('.jar')) list.push(path.join(dir, f)); } catch (e) { /* not a folder */ }
    }
    // the Minecraft launcher's client jar
    const mcDir = process.env.APPDATA ? path.join(process.env.APPDATA, '.minecraft') : path.join(os.homedir(), '.minecraft');
    if (version) list.push(path.join(mcDir, 'versions', version, `${version}.jar`));
    return list.filter(f => fs.existsSync(f));
}

// Turn "minecraft:oak_stairs[facing=east]" into { name, props }
function parseState(str) {
    const m = String(str).match(/^(?:minecraft:)?([a-z0-9_]+)(?:\[(.*)\])?$/);
    if (!m) return null;
    const props = {};
    if (m[2]) for (const kv of m[2].split(',')) { const [k, v] = kv.split('='); props[k] = v; }
    return { name: m[1], props };
}

export const KNOWN_HOUSES = {
    small_house: 'village/plains/houses/plains_small_house_1',
    small_house_2: 'village/plains/houses/plains_small_house_2',
    small_house_3: 'village/plains/houses/plains_small_house_3',
    small_house_4: 'village/plains/houses/plains_small_house_4',
    medium_house: 'village/plains/houses/plains_medium_house_1',
    big_house: 'village/plains/houses/plains_big_house_1',
};

export async function loadTemplate(version, name = 'small_house') {
    const rel = KNOWN_HOUSES[name] || name;
    const entry = `data/minecraft/structure/${rel}.nbt`;
    for (const jar of candidateJars(version)) {
        const data = readZipEntry(jar, entry);
        if (!data) continue;
        const { parsed } = await nbt.parse(data);
        const s = nbt.simplify(parsed);
        const blocks = [];
        for (const b of s.blocks) {
            const p = s.palette[b.state];
            let state = { name: p.Name.replace('minecraft:', ''), props: p.Properties || {} };
            if (state.name === 'jigsaw') state = parseState(b.nbt?.final_state || 'minecraft:air') || { name: 'air', props: {} };
            if (state.name === 'structure_void') continue;
            blocks.push({ x: b.pos[0], y: b.pos[1], z: b.pos[2], ...state });
        }
        return { name, size: s.size, blocks, source: jar };
    }
    return null;
}

// Which inventory item each block uses (null = needs nothing / skip)
function itemFor(block) {
    const { name, props } = block;
    if (name === 'air' || name === 'cave_air') return null;
    if (/_door$/.test(name) && props.half === 'upper') return null;
    if (/_bed$/.test(name) && props.part === 'head') return null;
    if (/_wall_torch$|^wall_torch$/.test(name)) return name.replace('wall_', '');
    if (name === 'dirt_path' || name === 'grass_block' || name === 'farmland') return 'dirt';
    if (/^potted_/.test(name)) return 'flower_pot';
    return name;
}

export function materialList(template, registry) {
    const counts = {};
    for (const b of template.blocks) {
        const item = itemFor(b);
        if (!item || !registry.itemsByName[item]) continue;
        counts[item] = (counts[item] || 0) + 1;
    }
    return counts;
}

const stateString = b => `minecraft:${b.name}${Object.keys(b.props).length ? '[' + Object.entries(b.props).map(([k, v]) => `${k}=${v}`).join(',') + ']' : ''}`;
const ATTACHED = /door|bed|torch|pane|ladder|carpet|pressure_plate|button|lantern|flower_pot|potted|banner|sign|bell/;

export async function buildStructure(bot, name = 'small_house') {
    const template = await loadTemplate(bot.version, name);
    if (!template) {
        log(bot, `I couldn't find the "${name}" template. It's read from your Minecraft or Paper jar for version ${bot.version}.`);
        return false;
    }
    // Resume an unfinished build of the same house at the same spot instead of starting a second one.
    const resume = bot._cbBuild && bot._cbBuild.name === name && !bot._cbBuild.done ? bot._cbBuild : null;
    const placedOk = (origin, b) => { const c = bot.blockAt(origin.offset(b.x, b.y, b.z)); return c && c.name === b.name; };
    // 1. site: in front of the bot, at its feet level, chosen now so "here" means here
    let o;
    if (resume) {
        o = resume.o;
        log(bot, `Continuing the unfinished ${name} at ${o.x}, ${o.y}, ${o.z}.`);
    } else {
    const yaw = bot.entity.yaw;
    const fwd = new Vec3(-Math.sin(yaw), 0, -Math.cos(yaw));
    const base = bot.entity.position.floored().offset(Math.round(fwd.x * 3), 0, Math.round(fwd.z * 3));
    const [tx, , tz] = template.size;
    const origin = base.offset(fwd.x < -0.5 ? -tx + 1 : 0, 0, fwd.z < -0.5 ? -tz + 1 : 0);
    // the template's lowest layer is the foundation, built at ground level - 1
    o = origin.offset(0, -1, 0);
    log(bot, `Building at ${o.x}, ${o.y}, ${o.z}.`);
    }
    bot._cbBuild = { name, o, done: false };
    // 2. materials (minus what's already built if resuming)
    const needed = materialList({ ...template, blocks: template.blocks.filter(b => !placedOk(o, b)) }, bot.registry);
    log(bot, `Building ${name} (${template.size.join('x')}). Materials: ${Object.entries(needed).map(([k, v]) => `${v} ${k}`).join(', ')}.`);
    const missing = [];
    for (const [item, n] of Object.entries(needed)) {
        if (bot.interrupt_code) return false;
        const have = bot.inventory.items().filter(i => i.name === item).reduce((a, i) => a + i.count, 0);
        if (have >= n) continue;
        const { ok } = await cb.obtainFlexible(bot, item, n);
        if (!ok) missing.push(item);
    }
    if (missing.length) { log(bot, `I couldn't get: ${missing.join(', ')}. Stopping before building.`); return false; }

    const [sx, sy, sz] = template.size;

    // 3. clear anything in the way (real digging), top down
    const targetAt = new Map(template.blocks.map(b => [`${b.x},${b.y},${b.z}`, b]));
    for (let y = sy - 1; y >= 0; y--) for (let x = 0; x < sx; x++) for (let z = 0; z < sz; z++) {
        if (bot.interrupt_code) return false;
        const want = targetAt.get(`${x},${y},${z}`);
        const pos = o.offset(x, y, z);
        const cur = bot.blockAt(pos);
        if (!cur || cur.name === 'air' || cur.name === 'cave_air') continue;
        if (want && want.name === cur.name) continue;
        if (y === 0 && (!want || want.name === 'air')) continue; // keep the ground where the template has nothing
        if (cur.name === 'water' || cur.name === 'lava') { await cmd(bot, `/setblock ${pos.x} ${pos.y} ${pos.z} minecraft:air`); continue; }
        await skills.goToPosition(bot, pos.x, pos.y, pos.z, 3);
        try { await bot.tool.equipForBlock(cur); await bot.dig(cur); } catch (e) { /* skip */ }
    }

    // 4. place bottom-up; solid blocks before doors, beds, torches and panes in each layer.
    // Blocks are placed with /setblock so stairs, doors and beds face the right way;
    // the bot walks to each spot and the matching item is taken from its inventory.
    const order = [...template.blocks].filter(b => b.name !== 'air')
        .sort((a, b) => a.y - b.y || (ATTACHED.test(a.name) - ATTACHED.test(b.name)) || a.x - b.x || a.z - b.z);
    const used = {};
    let placed = 0;
    for (const b of order) {
        if (bot.interrupt_code) break;
        const pos = o.offset(b.x, b.y, b.z);
        if (placedOk(o, b)) continue; // already there (resumed build)
        if (bot.entity.position.distanceTo(pos) > 4.5) {
            await skills.goToGoal(bot, new pf.goals.GoalNear(pos.x, pos.y, pos.z, 3)).catch(() => {});
        }
        const feet = bot.entity.position.floored();
        if (pos.equals(feet) || pos.equals(feet.offset(0, 1, 0))) await skills.moveAway(bot, 2).catch(() => {}); // don't wall ourselves in
        await cmd(bot, `/setblock ${pos.x} ${pos.y} ${pos.z} ${stateString(b)} replace`);
        const item = itemFor(b);
        if (item) used[item] = (used[item] || 0) + 1;
        placed++;
        if (placed % 25 === 0) await flushUsed(bot, used);
    }
    await flushUsed(bot, used);
    if (bot.interrupt_code) { log(bot, `Paused ${name} after ${placed} blocks. Run !buildHouse("${name}") again to continue.`); return false; }
    bot._cbBuild.done = true;
    // step out of the walls if we ended up inside them
    await skills.moveAway(bot, 2).catch(() => {});
    log(bot, `Finished ${name}: placed ${placed} blocks at ${o.x}, ${o.y}, ${o.z}.`);
    return true;
}

async function cmd(bot, command) {
    bot.chat(command);
    await new Promise(r => setTimeout(r, 120));
}

async function flushUsed(bot, used) {
    for (const [item, n] of Object.entries(used)) {
        if (n > 0) await cmd(bot, `/clear ${bot.username} minecraft:${item} ${n}`);
        used[item] = 0;
    }
}
