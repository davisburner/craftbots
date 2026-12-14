// CraftBots: CraftBot as a settlement manager (Settlements 0.8.0+ manager API).
// Talks to the plugin with "/settle api ..." (op only) and reads "SETTLE_API {json}" replies
// and "SETTLE_EVENT {json}" problem reports. The routine work is plain code; the language
// model only decides when to start or stop managing and answers the player.
import fs from 'fs';
import path from 'path';
import * as skills from './skills.js';
import * as settle from './craftbot_settlement.js';

const log = (bot, msg) => skills.log(bot, msg);
const ZONE_FOR_JOB = { lumber: 'forest', farm: 'farm', mine: 'mine', dig: 'dig' };
const REPORT_EVERY = 10 * 60 * 1000; // the same problem is told to the player at most every 10 minutes

// ---------------------------------------------------------------- API plumbing

let nextId = 1;

function listen(bot) {
    if (bot._cbApi) return bot._cbApi;
    const st = bot._cbApi = { waiting: new Map(), parts: new Map(), events: [] };
    bot.on('messagestr', (text, position) => {
        if (position === 'chat') return;
        const line = String(text).trim();
        try {
            if (line.startsWith('SETTLE_EVENT ')) {
                st.events.push(JSON.parse(line.slice(13)));
                if (st.events.length > 200) st.events.shift();
                if (bot._cbOnEvent) bot._cbOnEvent();
            } else if (line.startsWith('SETTLE_API ')) {
                const o = JSON.parse(line.slice(11));
                const w = st.waiting.get(o.id);
                if (w) { st.waiting.delete(o.id); w(o); }
            } else if (line.startsWith('SETTLE_API_PART ')) {
                const m = line.match(/^SETTLE_API_PART (\d+)\/(\d+) (\S+) (.*)$/s);
                if (!m) return;
                const [, i, n, id, chunk] = m;
                const parts = st.parts.get(id) || [];
                parts[+i - 1] = chunk;
                st.parts.set(id, parts);
                if (parts.filter(p => p !== undefined).length === +n) {
                    st.parts.delete(id);
                    const o = JSON.parse(parts.join(''));
                    const w = st.waiting.get(id);
                    if (w) { st.waiting.delete(id); w(o); }
                }
            }
        } catch (e) { /* a malformed line: ignore it */ }
    });
    return st;
}

// Run "/settle api <args>" and return its JSON ({ ok: false, error } on failure or no answer).
export async function api(bot, args, timeoutMs = 6000) {
    const st = listen(bot);
    const id = String(nextId++);
    const answer = new Promise(resolve => {
        st.waiting.set(id, resolve);
        setTimeout(() => { if (st.waiting.delete(id)) resolve({ ok: false, error: 'no answer (is Settlements 0.8.0+ installed and am I op?)' }); }, timeoutMs);
    });
    bot.chat(`/settle api ${args} id=${id}`);
    return answer;
}

// ---------------------------------------------------------------- who and what we manage

const stateFile = bot => path.join('bots', bot.username, 'craftbot_manager.json');
export function managed(bot) {
    if (bot._cbManage === undefined) {
        try { bot._cbManage = JSON.parse(fs.readFileSync(stateFile(bot), 'utf8')); } catch (e) { bot._cbManage = null; }
    }
    return bot._cbManage;
}
function saveManaged(bot) {
    fs.mkdirSync(path.dirname(stateFile(bot)), { recursive: true });
    fs.writeFileSync(stateFile(bot), JSON.stringify(bot._cbManage || null, null, 2));
}

export async function startManaging(bot, settlementName, player) {
    const found = await settle.resolveSettlement(bot, settlementName);
    if (!found) return 'There are no settlements on this server yet.';
    const r = await api(bot, `manager ${found.name} ${bot.username}`);
    if (!r.ok) return `I couldn't become manager of ${found.name}: ${r.error}`;
    listen(bot);
    bot._cbManage = { settlement: found.name, player: player || null, lastSeq: 0, told: {} };
    const st = await api(bot, `status ${found.name}`);
    if (st.ok) bot._cbManage.lastSeq = st.last_event || 0;
    saveManaged(bot);
    return `I'm managing ${found.name} now. I'll check on it every few minutes and tell ${player || 'you'} about problems I can't fix.`;
}

export async function stopManaging(bot) {
    const m = managed(bot);
    if (!m) return 'I wasn\'t managing a settlement.';
    await api(bot, `manager ${m.settlement} none`);
    bot._cbManage = null;
    saveManaged(bot);
    return `I've stopped managing ${m.settlement}.`;
}

// ---------------------------------------------------------------- one round of management

// Quick fixes that are only API calls (no walking): zones, delivery chests, beds.
// Returns { done: [...], needWork: bool, tell: [...] }.
export async function quickRound(bot) {
    const m = managed(bot);
    const out = { done: [], needWork: false, tell: [], status: null };
    if (!m) return out;
    const st = await api(bot, `status ${m.settlement}`, 10000);
    if (!st.ok) { out.tell.push(`I can't read ${m.settlement}: ${st.error}`); return out; }
    out.status = st;
    const workers = st.workers || [];
    const zones = st.zones || [];

    // 1. a worker with a job that needs a zone but has none of that type: give it the least busy zone
    for (const w of workers) {
        for (const job of w.skills || []) {
            const type = ZONE_FOR_JOB[job];
            if (!type) continue;
            const ofType = zones.filter(z => z.type === type);
            if (!ofType.length || ofType.some(z => (w.zones || []).includes(z.name))) continue;
            const load = z => workers.filter(o => (o.zones || []).includes(z.name)).length;
            const zone = ofType.sort((a, b) => load(a) - load(b))[0];
            const r = await api(bot, `worker ${w.name} assign ${zone.name}`);
            if (r.ok) { out.done.push(`assigned ${w.name} to the ${zone.name} ${type} zone`); w.zones = [...(w.zones || []), zone.name]; }
        }
    }

    // 2. no delivery chest and no warehouse: use the first storage
    const hasWarehouse = (st.buildings || []).some(b => b.type === 'warehouse' && (b.containers || []).length);
    if (!hasWarehouse && (st.storage || []).length) {
        for (const w of workers.filter(w => !w.chest && (w.skills || []).length)) {
            const r = await api(bot, `worker ${w.name} chest ${st.storage[0].name}`);
            if (r.ok) out.done.push(`set ${w.name}'s delivery chest to ${st.storage[0].name}`);
        }
    }

    // 3. homeless workers: free beds in houses
    const taken = new Set(workers.filter(w => w.home).map(w => `${w.home.x},${w.home.y},${w.home.z}`));
    const beds = (st.buildings || []).filter(b => b.type === 'house').flatMap(b => b.beds || [])
        .filter(b => !taken.has(`${b.x},${b.y},${b.z}`));
    let housed = 0;
    for (const w of workers.filter(w => !w.home)) {
        const bed = beds.shift();
        if (!bed) break;
        const r = await api(bot, `worker ${w.name} home ${bed.x} ${bed.y} ${bed.z}`);
        if (r.ok) { out.done.push(`gave ${w.name} a bed at ${bed.x} ${bed.y} ${bed.z}`); housed++; }
    }
    const noBed = (st.housing?.without_bed || 0) - housed;
    if (noBed > 0 && !beds.length) {
        tellOnce(bot, out, 'housing', `${noBed} worker(s) in ${m.settlement} have no bed. A house with beds (registered as a house) would fix that${(st.sites || []).some(s => s.building_type === 'house') ? '; one is already being built' : ''}.`);
    }

    // 4. work that needs walking: tools to hand over, orders or building sites short on materials
    out.needWork = workers.some(w => w.loaded && w.wants && !/^a tool, /.test(w.wants))
        || (st.orders || []).some(o => o.have < o.want)
        || (st.sites || []).some(s => s.missing && Object.keys(s.missing).length);

    // 5. problems from the plugin that need a player
    const events = [...(listen(bot).events.splice(0))];
    const ev = await api(bot, `events ${m.settlement} ${m.lastSeq || 0}`, 10000);
    if (ev.ok) for (const e of ev.events || []) if (!events.some(x => x.seq === e.seq)) events.push(e);
    for (const e of events) {
        m.lastSeq = Math.max(m.lastSeq || 0, e.seq || 0);
        if (e.kind !== 'PROBLEM') {
            if (e.type === 'SITE_COMPLETE' || e.type === 'MOVED_IN') out.done.push(`${e.worker}: ${e.message}`);
            continue;
        }
        if (['NOT_ASSIGNED', 'HOME_MISSING'].includes(e.type) && out.done.some(d => d.includes(e.worker))) continue; // just fixed
        if (e.type === 'TOOL_BROKE' || (e.type === 'NEEDS_EQUIPMENT' && workers.some(w => w.name === e.worker && w.wants && !/^a tool, /.test(w.wants)))) continue; // handled by the work round
        tellOnce(bot, out, `${e.worker}|${e.type}`, `${e.worker}: ${e.message}`);
    }
    saveManaged(bot);
    return out;
}

function tellOnce(bot, out, key, text) {
    const m = managed(bot);
    m.told = m.told || {};
    if (Date.now() - (m.told[key] || 0) < REPORT_EVERY) return;
    m.told[key] = Date.now();
    out.tell.push(text);
}

// The walking part: hand over tools, fill orders and building sites (reuses !helpSettlement).
export async function workRound(bot) {
    const m = managed(bot);
    if (!m) return false;
    return settle.helpSettlement(bot, m.settlement);
}

// ---------------------------------------------------------------- building and zoning by voice

function facingOf(bot) {
    // mineflayer: yaw 0 looks north (-z), PI/2 west, PI south, 3PI/2 east
    const yaw = ((bot.entity.yaw % (2 * Math.PI)) + 2 * Math.PI) % (2 * Math.PI);
    return ['n', 'w', 's', 'e'][Math.round(yaw / (Math.PI / 2)) % 4];
}

// Place a construction site a few blocks in front of the bot (builders do the building).
export async function placeBuildSite(bot, blueprint, type = '') {
    const m = managed(bot);
    const found = m ? { name: m.settlement } : await settle.resolveSettlement(bot, '');
    if (!found) return 'There are no settlements on this server yet.';
    const bps = await api(bot, 'blueprints');
    const bp = (bps.blueprints || []).find(b => b.name.toLowerCase() === String(blueprint).toLowerCase());
    if (bps.ok && !bp) {
        const names = (bps.blueprints || []).map(b => b.name).join(', ');
        return `There's no blueprint called ${blueprint}.${names ? ` Blueprints: ${names}.` : ' Save one first with /settle blueprint save.'}`;
    }
    // the site's middle goes far enough ahead that the bot isn't standing in it
    const reach = bp ? Math.ceil(Math.max(bp.size.x, bp.size.z) / 2) + 2 : 6;
    const p = bot.entity.position.floored();
    const f = facingOf(bot);
    const ahead = { n: [0, -reach], s: [0, reach], w: [-reach, 0], e: [reach, 0] }[f];
    const x = p.x + ahead[0], z = p.z + ahead[1], y = p.y - 1;
    const r = await api(bot, `build ${found.name} ${bp ? bp.name : blueprint} ${x} ${y} ${z} ${f}${type ? ` ${type}` : ''}`);
    if (!r.ok) return `I couldn't place the site: ${r.error}`;
    return `Placed construction site #${r.site} (${blueprint}) at ${r.min?.x}, ${r.min?.y}, ${r.min?.z}. A worker with a brick builds it once storage has the materials; I'll help bring them.`;
}

// Mark a work zone centred on the bot.
export async function markZone(bot, name, type, size) {
    const m = managed(bot);
    const found = m ? { name: m.settlement } : await settle.resolveSettlement(bot, '');
    if (!found) return 'There are no settlements on this server yet.';
    const half = Math.max(2, Math.min(48, Math.floor(size / 2)));
    const p = bot.entity.position.floored();
    const [down, up] = { forest: [3, 24], farm: [2, 3], mine: [6, 0], dig: [3, 3] }[type] || [2, 4];
    const r = await api(bot, `zone ${found.name} ${name} ${type} ${p.x - half} ${p.y - down} ${p.z - half} ${p.x + half} ${p.y + up} ${p.z + half}`);
    if (!r.ok) return `I couldn't make the zone: ${r.error}`;
    return `Made the ${type} zone "${name}" (${half * 2 + 1} x ${half * 2 + 1}) around ${p.x}, ${p.y}, ${p.z}${r.replaced ? ', replacing the old one' : ''}. I'll assign matching workers on my next check.`;
}

export async function managerReport(bot) {
    const m = managed(bot);
    if (!m) return 'I\'m not managing a settlement. Ask me to manage one first.';
    const st = await api(bot, `status ${m.settlement}`, 10000);
    if (!st.ok) return `I can't read ${m.settlement}: ${st.error}`;
    const ws = st.workers || [];
    const parts = [`${m.settlement}: ${ws.length} workers (${ws.filter(w => w.running).length} running).`];
    const byState = {};
    for (const w of ws) (byState[w.label || w.state] = byState[w.label || w.state] || []).push(w.name);
    parts.push(Object.entries(byState).map(([s, n]) => `${s}: ${n.join(', ')}`).join('; ') + '.');
    const open = (st.orders || []).filter(o => o.have < o.want);
    if (open.length) parts.push('Orders: ' + open.map(o => `${o.item} ${o.have}/${o.want}`).join(', ') + '.');
    for (const s of st.sites || []) parts.push(`Site #${s.id} ${s.blueprint}: ${s.percent ?? '?'}%${s.missing && Object.keys(s.missing).length ? `, missing ${Object.entries(s.missing).map(([k, v]) => `${v} ${k}`).join(', ')}` : ''}.`);
    if (st.housing) parts.push(`Beds ${st.housing.beds} for ${st.housing.workers} workers (${st.housing.without_bed} without).`);
    const wants = ws.filter(w => w.wants);
    if (wants.length) parts.push('Wants: ' + wants.map(w => `${w.name} ${w.wants}`).join('; ') + '.');
    return parts.join(' ');
}
