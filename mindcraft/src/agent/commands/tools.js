// CraftBots: general "get me anything" command plus recovery.
// The model only says WHAT it wants; obtainItem works out the recipe tree from game data,
// checks the inventory, then gathers, smelts and crafts in dependency order.
import * as cb from '../library/craftbot_skills.js';

function asAction(label, fn, timeoutMins = 20) {
    return async function (agent, ...args) {
        const result = await agent.actions.runAction(`action:${label}`, async () => {
            await fn(agent, ...args);
        }, { timeout: timeoutMins, resume: false });
        if (result.interrupted && !result.timedout) return;
        return result.message;
    };
}

const TOOL_SETS = {
    wooden: ['wooden_pickaxe', 'wooden_axe', 'wooden_sword', 'wooden_shovel'],
    stone: ['stone_pickaxe', 'stone_axe', 'stone_sword', 'stone_shovel'],
    iron: ['iron_pickaxe', 'iron_axe', 'iron_sword', 'iron_shovel'],
    diamond: ['diamond_pickaxe', 'diamond_axe', 'diamond_sword', 'diamond_shovel']
};

export const toolActions = [
    {
        name: '!obtainItem',
        description: 'Get any item from scratch. Works out the full recipe chain automatically: gathers logs, crafts planks and sticks, places a crafting table, mines stone or ore with the right pickaxe, smelts ingots, then crafts the item. Use this whenever asked to make, craft or get something, e.g. !obtainItem("wooden_axe", 1) or !obtainItem("torch", 16).',
        params: {
            'item_name': { type: 'ItemName', description: 'The item to get, e.g. stone_pickaxe, oak_planks, chest, iron_ingot.' },
            'num': { type: 'int', description: 'How many to have in total.', domain: [1, Number.MAX_SAFE_INTEGER] }
        },
        perform: asAction('obtainItem', async (agent, item_name, num) => {
            const bot = agent.bot;
            const ok = await cb.obtainItem(bot, item_name, num);
            const have = bot.inventory.items().filter(i => i.name === item_name).reduce((n, i) => n + i.count, 0);
            cb.log(bot, ok ? `Done: I have ${have} ${item_name}.` : `Could not finish ${item_name}; I have ${have}.`);
        })
    },
    {
        name: '!makeTools',
        description: 'Make a full set of tools (pickaxe, axe, sword, shovel) of a material, gathering everything needed. Material is "wooden", "stone", "iron" or "diamond".',
        params: {
            'material': { type: 'string', description: 'wooden, stone, iron or diamond' }
        },
        perform: asAction('makeTools', async (agent, material) => {
            const bot = agent.bot;
            const set = TOOL_SETS[String(material).toLowerCase().replace(/^wood$/, 'wooden')];
            if (!set) { cb.log(bot, `Unknown material "${material}". Use wooden, stone, iron or diamond.`); return; }
            const made = [];
            for (const tool of set) {
                if (bot.interrupt_code) return;
                if (await cb.obtainItem(bot, tool, 1)) made.push(tool);
                else { cb.log(bot, `Stopped at ${tool}.`); break; }
            }
            cb.log(bot, made.length ? `Tools ready: ${made.join(', ')}.` : 'Could not make any tools.');
        }, 30)
    },
    {
        name: '!unstuck',
        description: 'Get unstuck: climbs down from trees, digs out to the surface if boxed in, and moves to open ground. Use when stuck, trapped, on top of a tree, or not moving.',
        params: {},
        perform: asAction('unstuck', async (agent) => {
            await cb.unstuck(agent.bot);
        }, 3)
    }
];
