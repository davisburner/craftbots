import fs from 'fs';

const settings = {
    "minecraft_version": "auto", // or specific version like "1.21.6"
    "host": "localhost", // CraftBots: the real server address goes in server.local.json (not in git)
    "port": 25565, // set to -1 to automatically scan for open ports
    "auth": "offline", // or "microsoft"

    // the mindserver manages all agents and hosts the UI
    "mindserver_port": 8080,
    "auto_open_ui": true, // opens UI in browser on startup
    
    "base_profile": "assistant", // survival, assistant, creative, or god_mode
    "profiles": [
        "./profiles/craftbot_qwen.json", // CraftBots: local qwen3:8b via Ollama
        // "./profiles/craftbot.json", // CraftBots: local Andy-4 via Ollama
        // "./andy.json",
        // "./profiles/gpt.json",
        // "./profiles/claude.json",
        // "./profiles/gemini.json",
        // "./profiles/llama.json",
        // "./profiles/qwen.json",
        // "./profiles/grok.json",
        // "./profiles/mistral.json",
        // "./profiles/deepseek.json",
        // "./profiles/mercury.json",
        // "./profiles/andy-4.json", // Supports up to 75 messages!

        // using more than 1 profile requires you to /msg each bot indivually
        // individual profiles override values from the base profile
    ],

    "load_memory": false, // load memory from previous session
    "init_message": "Say hello and that you can gather resources and manage the storage room.", // sends to all on spawn
    "only_chat_with": [], // users that the bots listen to and send general messages to. if empty it will chat publicly

    "speak": false,
    // allows all bots to speak through text-to-speech. 
    // specify speech model inside each profile with format: {provider}/{model}/{voice}.
    // if set to "system" it will use basic system text-to-speech. 
    // Works on windows and mac, but linux requires you to install the espeak package through your package manager eg: `apt install espeak` `pacman -S espeak`.

    "chat_ingame": true, // bot responses are shown in minecraft chat
    "language": "en", // translate to/from this language. Supports these language names: https://cloud.google.com/translate/docs/languages
    "render_bot_view": false, // show bot's view in browser at localhost:3000, 3001...

    "allow_insecure_coding": false, // allows newAction command and model can write/run code on your computer. enable at own risk
    "allow_vision": false, // allows vision model to interpret screenshots as inputs
    "blocked_actions" : ["!checkBlueprint", "!checkBlueprintLevel", "!getBlueprint", "!getBlueprintLevel"] , // commands to disable and remove from docs. Ex: ["!setMode"]
    "code_timeout_mins": -1, // minutes code is allowed to run. -1 for no timeout
    "relevant_docs_count": 5, // number of relevant code function docs to select for prompting. -1 for all

    "max_messages": 25, // max number of messages to keep in context
    "num_examples": 3, // number of examples to give to the model
    "max_commands": -1, // max number of commands that can be used in consecutive responses. -1 for no limit
    "show_command_syntax": "full", // "full", "shortened", or "none"
    "narrate_behavior": true, // chat simple automatic actions ('Picking up item!')
    "chat_bot_messages": true, // publicly chat messages to other bots

    "spawn_timeout": 30, // num seconds allowed for the bot to spawn before throwing error. Increase when spawning takes a while.
    "block_place_delay": 0, // delay between placing blocks (ms) if using newAction. helps avoid bot being kicked by anti-cheat mechanisms on servers.
  
    "log_all_prompts": false, // log ALL prompts to file
};

// CraftBots: server addresses live in mindcraft/server.local.json (gitignored, so they never reach GitHub).
// Either one server:   { "host": "your.server.ip", "port": 25565 }
// or several to pick from:
//   { "use": "akliz", "servers": { "akliz": { "host": "...", "port": 12345 }, "local": { "host": "localhost", "port": 25565 } } }
// start-local.bat / start-akliz.bat pick one by setting CRAFTBOT_SERVER.
try {
    const local = JSON.parse(fs.readFileSync(new URL('./server.local.json', import.meta.url), 'utf8'));
    if (local.servers) {
        const pick = process.env.CRAFTBOT_SERVER || local.use || Object.keys(local.servers)[0];
        const chosen = local.servers[pick];
        if (!chosen) throw new Error(`server.local.json has no server called "${pick}"`);
        Object.assign(settings, chosen);
        console.log(`CraftBots: connecting to "${pick}" (${settings.host}:${settings.port})`);
    } else {
        Object.assign(settings, local);
    }
} catch (e) {
    if (e.code !== 'ENOENT') console.error('CraftBots: problem reading server.local.json:', e.message);
}

export default settings;
