// 企业微信「智能机器人」长连接小服务：
// 用 Bot ID + Secret 保持 WebSocket 连接，暴露本地 HTTP 给 Java 后端主动推送。
// 说明：企微要求先在会话里给机器人发过消息，并且群聊推送需要 chatid——
// 本服务会自动记录收到的会话 chatid（用户 @ 机器人一次即可），默认推给最近一个群聊。
import fs from 'node:fs'
import http from 'node:http'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import AiBot from '@wecom/aibot-node-sdk'

const DIR = path.dirname(fileURLToPath(import.meta.url))
const CONFIG_FILE = path.join(DIR, 'config.local.json')
const STATE_FILE = path.join(DIR, 'state.json')

/** 读取本地配置（env 优先于 config.local.json） */
function loadConfig() {
  let file = {}
  try {
    file = JSON.parse(fs.readFileSync(CONFIG_FILE, 'utf8'))
  } catch {
    // 无本地配置文件时只依赖环境变量
  }
  return {
    botId: process.env.WECOM_BOT_ID || file.botId || '',
    secret: process.env.WECOM_BOT_SECRET || file.secret || '',
    port: Number(process.env.WECOM_BOT_PORT || file.port || 20100),
    chatid: process.env.WECOM_BOT_CHATID || file.chatid || '',
  }
}

/** 已见过的会话（chatid → 信息），用于没有指定群时选最近活跃的群 */
function loadState() {
  try {
    return JSON.parse(fs.readFileSync(STATE_FILE, 'utf8'))
  } catch {
    return { chats: {} }
  }
}

const config = loadConfig()
const state = loadState()
let connected = false
let client = null
let reconnectTimer = null

if (!config.botId || !config.secret) {
  console.error('[wecom-bot] 缺少 Bot ID 或 Secret（config.local.json 或环境变量），退出')
  process.exit(1)
}

function saveState() {
  try {
    fs.writeFileSync(STATE_FILE, JSON.stringify(state, null, 2))
  } catch (e) {
    console.warn('[wecom-bot] 保存 state 失败:', e.message)
  }
}

/** 建连；被其他连接顶掉后自动重连（机器人同一时间只允许一条长连接） */
function start() {
  if (reconnectTimer) {
    clearTimeout(reconnectTimer)
    reconnectTimer = null
  }
  client = new AiBot.WSClient({ botId: config.botId, secret: config.secret })

  client.on('authenticated', () => {
    connected = true
    console.log('[wecom-bot] 认证成功，长连接就绪')
  })

  client.on('disconnected', () => {
    connected = false
    console.warn('[wecom-bot] 连接断开，2 秒后重连')
    scheduleReconnect()
  })

  client.on('error', (e) => {
    connected = false
    console.warn('[wecom-bot] 连接异常:', e?.message || e)
    scheduleReconnect()
  })

  client.on('message', (frame) => {
    const body = frame?.body || {}
    if (body.chatid) {
      state.chats[body.chatid] = {
        chattype: body.chattype || '',
        from: body.from?.userid || '',
        lastSeen: Date.now(),
      }
      saveState()
      console.log(`[wecom-bot] 记录会话 chatid=${body.chatid} chattype=${body.chattype || ''}`)
    }
    const text = body.text?.content || ''
    console.log(`[wecom-bot] 收到消息 from=${body.from?.userid || ''} chattype=${body.chattype || ''} text=${text}`)
  })

  client.connect()
  console.log('[wecom-bot] 正在连接企微智能机器人…')
}

function scheduleReconnect() {
  if (reconnectTimer) return
  reconnectTimer = setTimeout(() => {
    reconnectTimer = null
    try {
      client?.disconnect?.()
    } catch {
      // 旧连接可能已关闭
    }
    start()
  }, 2000)
}

start()

/** 选目标会话：显式 > 配置默认 > 最近活跃的群聊 > 最近活跃会话 */
function pickChatid(explicit) {
  if (explicit) return explicit
  if (config.chatid) return config.chatid
  const chats = Object.entries(state.chats || {})
  if (chats.length === 0) return ''
  const groups = chats.filter(([, v]) => v.chattype === 'group')
  const pool = groups.length > 0 ? groups : chats
  pool.sort((a, b) => (b[1].lastSeen || 0) - (a[1].lastSeen || 0))
  return pool[0][0]
}

function json(res, code, obj) {
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8' })
  res.end(JSON.stringify(obj))
}

const server = http.createServer((req, res) => {
  if (req.method === 'GET' && req.url === '/health') {
    return json(res, 200, { connected, chats: state.chats || {}, defaultChatid: pickChatid('') })
  }
  if (req.method === 'POST' && req.url === '/send') {
    let raw = ''
    req.on('data', (c) => { raw += c })
    req.on('end', async () => {
      let payload
      try {
        payload = JSON.parse(raw || '{}')
      } catch {
        return json(res, 400, { ok: false, error: '请求体不是合法 JSON' })
      }
      const content = (payload.content || '').trim()
      if (!content) {
        return json(res, 400, { ok: false, error: 'content 不能为空' })
      }
      if (!connected) {
        return json(res, 503, { ok: false, error: '长连接未就绪（认证中或断线重连中）' })
      }
      const chatid = pickChatid(payload.chatid)
      if (!chatid) {
        return json(res, 400, {
          ok: false,
          error: '还没有可推送的会话：请先在目标群里 @机器人 发一条消息，让服务拿到 chatid',
        })
      }
      try {
        await client.sendMessage(chatid, { msgtype: 'markdown', markdown: { content } })
        console.log(`[wecom-bot] 已推送 markdown 到 chatid=${chatid}`)
        return json(res, 200, { ok: true, chatid })
      } catch (e) {
        console.warn('[wecom-bot] 推送失败:', e.message)
        return json(res, 500, { ok: false, error: e.message })
      }
    })
    return
  }
  json(res, 404, { ok: false, error: 'not found' })
})

server.listen(config.port, '127.0.0.1', () => {
  console.log(`[wecom-bot] HTTP 监听 127.0.0.1:${config.port}（POST /send, GET /health）`)
})
