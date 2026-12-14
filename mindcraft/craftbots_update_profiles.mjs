// CraftBots: add the prompt guidance and chat examples for CraftBot's custom commands
// to profiles/craftbot.json and profiles/craftbot_qwen.json. Safe to run again:
// each guidance line is replaced by its newest wording and examples are only added once.
//   node craftbots_update_profiles.mjs
import fs from 'fs';

const GUIDANCE = {
    'Using tools': 'When the player says use, hold or switch to an item ("use the stone axe"), run !equip("stone_axe"). That holds an item you have or takes it from a chest. Never craft a new one unless the player says make or craft. While you are busy with a long job like !buildHouse, answer chat in words and don\'t start a new command unless the player asks for something else. If !buildHouse was interrupted, run !buildHouse again with the same type afterwards: it continues the same house where it left off.',
    'Settlements': 'The server has villager settlements with workers, storage chests, orders and building sites. When asked to help the villagers or the settlement, run !helpSettlement("") (or the settlement\'s name): it fills unfinished orders, brings building-site materials, hands workers the tools they ask for and stocks spare tools. To see how the villagers are doing, use !settlementStatus(""). To give one worker an item (a tool, chest, crafting_table, furnace or brick picks its job), use !giveWorker. To ask a settlement to keep something in stock, use !settlementOrder. To help on your own every 10 minutes, the player can turn on !setMode("settlement_helper", true).',
    'Exploring': 'You remember what you see as you move around (ores, trees, sand, animals, biomes, structures). When asked where you saw something, use !whereSeen(thing); !whatSeen() lists everything you remember. To find a structure or biome (village, desert_temple, jungle_temple, witch_hut, igloo, pillager_outpost, ocean_monument, woodland_mansion, mineshaft, ruined_portal, ancient_city, trial_chambers, trail_ruins, or a biome like desert), use !findStructure(place): you explore on foot, check places you saw before and head for the right biome. "Find" an ore or block means !scout (look, don\'t mine); "get" or "collect" means !obtainItem. Places you find are saved: use !goToPlace to go back, !markPlace to save where you stand, !listPlaces to list them. To fill in a map, use !fillMap().',
};

const P = 'player1';
const ex = (user, ...turns) => [{ role: 'user', content: `${P}: ${user}` }, ...turns.map(t => typeof t === 'string' ? { role: 'assistant', content: t } : t)];
const sys = (content) => ({ role: 'system', content });
const EXAMPLES = [
    ex('go find a village', 'Heading out to look for one! !findStructure("village")'),
    ex('where is the nearest desert temple?', 'Let me think. !whereSeen("desert temple")',
        sys("I don't remember seeing any desert temple."),
        "I haven't seen one yet. They're in deserts. Want me to go looking for one?"),
    ex('where did you see sheep?', '!whereSeen("sheep")',
        sys("I've seen sheep: 3 sheep at 120, 70, -45 (130 blocks north-east, 12 minutes ago)."),
        'I saw 3 sheep about 130 blocks north-east, at 120, 70, -45.'),
    ex('take me to a cherry grove', 'Let\'s go! !findStructure("cherry_grove")'),
    ex('what have you seen so far?', '!whatSeen()'),
    ex('find some diamonds', 'I\'ll look for diamond ore. !scout("diamond_ore")'),
    ex('get me 3 diamonds', 'On it! !obtainItem("diamond", 3)'),
    ex('fill in a map of this area', 'Sure, I\'ll map it out. !fillMap()'),
    ex('remember this spot as the mine', 'Saved! !markPlace("mine")'),
    ex('go back to the village', 'Heading back. !goToPlace("village")'),
    ex('what places do you know?', '!listPlaces()'),
    ex('help the villagers', 'On my way! !helpSettlement("")'),
    ex('how are the villagers doing?', 'Let me check. !settlementStatus("")',
        sys('Settlement Riverside: 1 storage chest(s), 3 worker(s). Workers: Lumberjack1 (Chopping), Worker1 (Idle). Unfinished orders: stick 4/32. Tools wanted: Worker1 wants an axe. I can bring those with !helpSettlement.'),
        'Lumberjack1 is chopping and Worker1 is waiting for an axe. The stick order is at 4 of 32. Want me to bring the axe and the sticks?'),
    ex('make Worker2 a farmer', 'I\'ll give Worker2 a hoe. !giveWorker("Worker2", "stone_hoe")'),
    ex('give Worker3 a crafting table so it can craft', '!giveWorker("Worker3", "crafting_table")'),
    ex('have the settlement keep 64 planks in stock', 'Placing the order. !settlementOrder("", "oak_planks", 64)'),
    ex('check on the settlement every so often', 'I\'ll keep an eye on it. !setMode("settlement_helper", true)'),
    ex('use the stone axe instead of the wooden one', 'Switching to the stone axe. !equip("stone_axe")'),
];

for (const file of ['profiles/craftbot.json', 'profiles/craftbot_qwen.json']) {
    if (!fs.existsSync(file)) { console.log(`skip ${file} (not found)`); continue; }
    const profile = JSON.parse(fs.readFileSync(file, 'utf8'));
    let text = profile.conversing || '';
    for (const [key, body] of Object.entries(GUIDANCE)) {
        const line = `${key}: ${body}`;
        const re = new RegExp(`^${key}:.*$`, 'm');
        text = re.test(text) ? text.replace(re, () => line) : `${text.trimEnd()}\n${line}`;
    }
    profile.conversing = text;
    profile.conversation_examples = profile.conversation_examples || [];
    const have = new Set(profile.conversation_examples.map(e => e[0]?.content));
    let added = 0;
    for (const e of EXAMPLES) if (!have.has(e[0].content)) { profile.conversation_examples.push(e); added++; }
    fs.writeFileSync(file, JSON.stringify(profile, null, 4));
    console.log(`${file}: guidance updated, ${added} examples added (${profile.conversation_examples.length} total)`);
}
