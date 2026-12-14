// CraftBots: show "Thinking..." above the bot's head while the language model is generating.
// Uses a scoreboard team suffix, which Minecraft draws after the name on the nametag.
// Needs the bot to be an operator (op CraftBot); without op the commands just fail quietly.
const TEAM = 'cb_thinking';
const SUFFIX_ON = '{"text":" Thinking...","color":"gray","italic":true}';
const SUFFIX_OFF = '""';

let ready = false;
let active = 0;

export function setupThinking(bot, name) {
    // stop every team change from being echoed to other ops' chat
    bot.chat('/gamerule logAdminCommands false');
    bot.chat(`/team add ${TEAM}`);
    bot.chat(`/team join ${TEAM} ${name}`);
    bot.chat(`/team modify ${TEAM} suffix ${SUFFIX_OFF}`);
    ready = true;
}

export function setThinking(bot, on) {
    if (!ready || !bot?.entity) return;
    active = Math.max(0, active + (on ? 1 : -1));
    const show = active > 0;
    try { bot.chat(`/team modify ${TEAM} suffix ${show ? SUFFIX_ON : SUFFIX_OFF}`); } catch (e) { /* not connected */ }
}
