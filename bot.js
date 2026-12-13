// Minecraft helper bot: joins a Java Edition server as a normal, visible player
// and follows chat commands like "!follow", "!come", "!wood 10", "!mine iron_ore 5", "!give oak_log 16".
const fs = require('fs')
const path = require('path')
const mineflayer = require('mineflayer')
const { pathfinder, Movements, goals } = require('mineflayer-pathfinder')
const collectBlock = require('mineflayer-collectblock').plugin
const toolPlugin = require('mineflayer-tool').plugin

// ---------- config ----------
const configPath = path.join(__dirname, 'config.json')
const fileConfig = fs.existsSync(configPath) ? JSON.parse(fs.readFileSync(configPath, 'utf8')) : {}
const config = {
  host: process.env.MC_HOST || fileConfig.host || 'localhost',
  port: Number(process.env.MC_PORT || fileConfig.port || 25565),
  username: process.env.MC_USERNAME || fileConfig.username || 'HelperBot',
  auth: process.env.MC_AUTH || fileConfig.auth || 'offline', // 'offline' or 'microsoft'
  version: process.env.MC_VERSION || fileConfig.version || false, // false = auto-detect
  owners: (process.env.MC_OWNERS ? process.env.MC_OWNERS.split(',') : fileConfig.owners || []).map(s => s.trim()).filter(Boolean),
  prefix: process.env.MC_PREFIX ?? fileConfig.prefix ?? '!',
  reconnect: fileConfig.reconnect ?? true
}

const MAX_SEARCH_DISTANCE = 64
const MAX_BATCH = 64

let bot
let reconnectDelay = 5000

function createBot () {
  bot = mineflayer.createBot({
    host: config.host,
    port: config.port,
    username: config.username,
    auth: config.auth,
    version: config.version || undefined,
    profilesFolder: path.join(__dirname, 'nmp-cache') // stores the Microsoft login token after the first sign-in
  })

  bot.loadPlugin(pathfinder)
  bot.loadPlugin(toolPlugin)
  bot.loadPlugin(collectBlock)

  bot.once('spawn', () => {
    reconnectDelay = 5000
    const movements = new Movements(bot)
    movements.canDig = true
    movements.allow1by1towers = true
    bot.pathfinder.setMovements(movements)
    console.log(`[bot] Joined ${config.host}:${config.port} as ${bot.username} (Minecraft ${bot.version})`)
    bot.chat(`Hi! I'm ${bot.username}. Say "${config.prefix}help" to see what I can do.`)
  })

  bot.on('chat', (username, message) => {
    if (username === bot.username) return
    if (config.prefix && !message.startsWith(config.prefix)) return
    if (config.owners.length && !config.owners.includes(username)) return
    const text = config.prefix ? message.slice(config.prefix.length) : message
    const [cmd, ...args] = text.trim().split(/\s+/)
    handleCommand(username, (cmd || '').toLowerCase(), args).catch(err => {
      // a new command or !stop interrupts the current one; that is not an error worth announcing
      if (/goal (was )?changed|cancel|stopped|interrupt/i.test(err.message) || err.name === 'GoalChanged') return
      console.error(`[bot] ${cmd} failed:`, err)
      say(`Couldn't do that: ${err.message}`)
    })
  })

  bot.on('death', () => { say('I died. Respawning...') })
  bot.on('kicked', reason => console.log('[bot] Kicked:', typeof reason === 'string' ? reason : JSON.stringify(reason)))
  bot.on('error', err => console.error('[bot] Error:', err.message))
  bot.on('end', reason => {
    console.log(`[bot] Disconnected (${reason}).`)
    if (!config.reconnect) return
    console.log(`[bot] Reconnecting in ${reconnectDelay / 1000}s...`)
    setTimeout(createBot, reconnectDelay)
    reconnectDelay = Math.min(reconnectDelay * 2, 60000)
  })
}

function say (msg) {
  if (bot && bot.entity) bot.chat(msg)
}

// ---------- commands ----------
const HELP = [
  'come - walk to you',
  'follow [player] - follow you (or someone else)',
  'stop - stop whatever I am doing',
  'wood [n] - chop n logs (default 10)',
  'mine <block> [n] - mine n blocks, e.g. mine iron_ore 5',
  'give <item|all> [n] - toss items to you',
  'inv - list what I am carrying',
  'where - tell you my coordinates'
]

async function handleCommand (username, cmd, args) {
  switch (cmd) {
    case 'help':
      for (const line of HELP) say(`${config.prefix}${line}`)
      return
    case 'come':
    case 'here':
      return comeTo(username)
    case 'follow':
      return follow(args[0] || username)
    case 'stop':
      return stopAll()
    case 'wood':
    case 'chop':
      return collectWood(parseCount(args[0], 10))
    case 'mine':
      if (!args[0]) return say(`Usage: ${config.prefix}mine <block> [n]`)
      return mineBlocks(args[0].toLowerCase(), parseCount(args[1], 1))
    case 'give':
      if (!args[0]) return say(`Usage: ${config.prefix}give <item|all> [n]`)
      return giveItems(username, args[0].toLowerCase(), args[1] ? parseCount(args[1], 1) : null)
    case 'inv':
    case 'inventory':
      return listInventory()
    case 'where': {
      const p = bot.entity.position
      return say(`I'm at ${Math.floor(p.x)}, ${Math.floor(p.y)}, ${Math.floor(p.z)}`)
    }
    default:
      return say(`I don't know "${cmd}". Try ${config.prefix}help`)
  }
}

function parseCount (value, fallback) {
  const n = parseInt(value, 10)
  if (Number.isNaN(n) || n < 1) return fallback
  return Math.min(n, MAX_BATCH)
}

function playerEntity (username) {
  const player = bot.players[username]
  return player && player.entity
}

async function comeTo (username) {
  const target = playerEntity(username)
  if (!target) return say(`I can't see you, ${username}. Get within render distance and try again.`)
  stopAll(true)
  say('On my way!')
  const p = target.position
  await bot.pathfinder.goto(new goals.GoalNear(p.x, p.y, p.z, 2))
  say('Here!')
}

function follow (username) {
  const target = playerEntity(username)
  if (!target) return say(`I can't see ${username}.`)
  stopAll(true)
  bot.pathfinder.setGoal(new goals.GoalFollow(target, 2), true)
  say(`Following ${username}. Say ${config.prefix}stop when done.`)
}

function stopAll (silent = false) {
  bot.pathfinder.setGoal(null)
  if (bot.collectBlock.cancelTask) bot.collectBlock.cancelTask().catch(() => {})
  bot.stopDigging()
  if (!silent) say('Stopped.')
}

function findBlocksMatching (matcher, count) {
  const ids = bot.registry.blocksArray.filter(b => matcher(b.name)).map(b => b.id)
  if (!ids.length) return []
  return bot.findBlocks({ matching: ids, maxDistance: MAX_SEARCH_DISTANCE, count })
    .map(pos => bot.blockAt(pos))
    .filter(Boolean)
}

async function collect (blocks, label) {
  let got = 0
  for (const block of blocks) {
    try {
      await bot.collectBlock.collect(block, { ignoreNoPath: true })
      got++
    } catch (err) {
      if (/cancel/i.test(err.message)) break
      console.log(`[bot] Skipped a ${label} block: ${err.message}`)
    }
  }
  return got
}

async function collectWood (count) {
  const logs = findBlocksMatching(name => name.endsWith('_log') || name.endsWith('_stem'), count)
  if (!logs.length) return say(`I can't find any trees within ${MAX_SEARCH_DISTANCE} blocks.`)
  say(`Chopping ${Math.min(count, logs.length)} logs...`)
  const got = await collect(logs.slice(0, count), 'log')
  say(`Done. I chopped ${got} log${got === 1 ? '' : 's'}.`)
}

async function mineBlocks (name, count) {
  const blockType = bot.registry.blocksByName[name]
  if (!blockType) return say(`"${name}" isn't a block name I know. Use the id, e.g. iron_ore or stone.`)
  // also match deepslate variants: "iron_ore" also finds "deepslate_iron_ore"
  const blocks = findBlocksMatching(n => n === name || n === `deepslate_${name}`, count)
  if (!blocks.length) return say(`I can't see any ${name} within ${MAX_SEARCH_DISTANCE} blocks.`)
  say(`Mining ${Math.min(count, blocks.length)} ${name}...`)
  const got = await collect(blocks.slice(0, count), name)
  say(`Done. I mined ${got} ${name}.`)
}

async function giveItems (username, itemName, count) {
  const target = playerEntity(username)
  if (!target) return say(`I can't see you, ${username}.`)
  const items = bot.inventory.items()
  const toGive = itemName === 'all' ? items : items.filter(i => i.name === itemName)
  if (!toGive.length) return say(itemName === 'all' ? "I'm not carrying anything." : `I don't have any ${itemName}.`)

  stopAll(true)
  await bot.pathfinder.goto(new goals.GoalNear(target.position.x, target.position.y, target.position.z, 2))
  await bot.lookAt(target.position.offset(0, target.height, 0))

  if (itemName === 'all') {
    for (const item of toGive) await bot.tossStack(item)
    return say('Here you go, that is everything.')
  }
  const have = toGive.reduce((sum, i) => sum + i.count, 0)
  const amount = count ? Math.min(count, have) : have
  await bot.toss(toGive[0].type, null, amount)
  say(`Here's ${amount} ${itemName}.`)
}

function listInventory () {
  const totals = {}
  for (const item of bot.inventory.items()) totals[item.name] = (totals[item.name] || 0) + item.count
  const entries = Object.entries(totals).map(([name, n]) => `${n} ${name}`)
  say(entries.length ? `I have: ${entries.join(', ')}` : 'My inventory is empty.')
}

createBot()
