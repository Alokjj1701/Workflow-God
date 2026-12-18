#!/usr/bin/env node
// Lets Claude Desktop use Workflow God's design tools.
//
// Claude Desktop starts local MCP servers as programs that talk over stdin/stdout. This script is
// that program: it passes each message on to Workflow God's MCP endpoint over HTTP, with your
// personal token, and passes the replies back. It needs Node 18 or newer and nothing else.
//
// Settings (environment variables, set in Claude Desktop's config):
//   WG_MCP_URL  the endpoint, e.g. http://localhost:8080/mcp
//   WG_TOKEN    your personal token from the Connect Claude screen (starts with wgp_)

import { createInterface } from 'node:readline'

const url = process.env.WG_MCP_URL || 'http://localhost:8080/mcp'
const token = process.env.WG_TOKEN || ''
let protocolVersion = null
let sessionId = null

const log = (...a) => console.error('[workflow-god]', ...a)
const send = (msg) => process.stdout.write(JSON.stringify(msg) + '\n')
const fail = (id, message, code = -32000) => {
  if (id !== undefined && id !== null) send({ jsonrpc: '2.0', id, error: { code, message } })
  else log(message)
}

if (!token) log('WG_TOKEN is not set. Make a token on the Connect Claude screen and add it to the config.')

async function forward(line) {
  let msg
  try {
    msg = JSON.parse(line)
  } catch {
    return fail(null, 'Ignored a line that is not JSON')
  }
  const id = Array.isArray(msg) ? null : msg.id
  const headers = {
    'Content-Type': 'application/json',
    Accept: 'application/json, text/event-stream',
    Authorization: 'Bearer ' + token,
  }
  if (protocolVersion) headers['MCP-Protocol-Version'] = protocolVersion
  if (sessionId) headers['Mcp-Session-Id'] = sessionId

  let res
  try {
    res = await fetch(url, { method: 'POST', headers, body: line })
  } catch (e) {
    return fail(id, `Workflow God isn't reachable at ${url}. Is the server running? (${e.cause?.code || e.message})`)
  }
  sessionId = res.headers.get('mcp-session-id') || sessionId
  if (res.status === 202 || res.status === 204) return

  const type = res.headers.get('content-type') || ''
  const text = await res.text()
  if (type.includes('text/event-stream')) {
    for (const block of text.split(/\r?\n\r?\n/)) {
      const data = block.split(/\r?\n/).filter((l) => l.startsWith('data:')).map((l) => l.slice(5).trimStart()).join('\n')
      if (data) handleReply(JSON.parse(data))
    }
    return
  }
  let reply
  try {
    reply = JSON.parse(text)
  } catch {
    return fail(id, `Workflow God answered with HTTP ${res.status} and no JSON`)
  }
  if (!res.ok && reply?.error && id !== undefined && id !== null) reply.id = id // tie auth errors to the request
  handleReply(reply)
}

function handleReply(reply) {
  for (const r of Array.isArray(reply) ? reply : [reply]) {
    if (r?.result?.protocolVersion) protocolVersion = r.result.protocolVersion
  }
  if (!Array.isArray(reply) && reply?.id === null && reply?.error) return log(reply.error.message)
  send(reply)
}

// Messages are forwarded in order, one at a time, so replies keep the order Claude expects.
let queue = Promise.resolve()
const rl = createInterface({ input: process.stdin })
rl.on('line', (line) => {
  if (!line.trim()) return
  queue = queue.then(() => forward(line)).catch((e) => log('Unexpected error:', e?.message || e))
})
rl.on('close', () => queue.then(() => process.exit(0)))
