import { useEffect, useState } from 'react'
import { api, ApiError, when, type ConnectInfo } from '../api'
import { Icon } from '../ui'

/**
 * Connect Claude Desktop or Claude Code to this server, so an admin can change the design from
 * there with their own Claude plan and no API key. The token is shown once, right after it's made.
 */

type App = 'desktop' | 'code'

function Copyable({ text, label }: { text: string; label: string }) {
  const [done, setDone] = useState(false)
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(text)
      setDone(true)
      window.setTimeout(() => setDone(false), 1600)
    } catch { /* clipboard blocked; the text can still be selected */ }
  }
  return (
    <div className="cc-code">
      <pre className="mono" aria-label={label}>{text}</pre>
      <button className="d-icon cc-copy" title={done ? 'Copied' : 'Copy'} aria-label={'Copy ' + label} onClick={copy}>
        {done ? <Icon.check /> : <Icon.copy />}
      </button>
    </div>
  )
}

export default function ConnectClaude({ onBack }: { onBack: () => void }) {
  const [info, setInfo] = useState<ConnectInfo | null>(null)
  const [app, setApp] = useState<App>(() => (localStorage.getItem('wg-connect-app') as App) || 'desktop')
  const [name, setName] = useState('')
  const [token, setToken] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [confirmRevoke, setConfirmRevoke] = useState<number | null>(null)

  const load = () => api.connectInfo().then(setInfo).catch((e) => setError((e as ApiError).message))
  useEffect(() => { load() }, [])
  useEffect(() => { localStorage.setItem('wg-connect-app', app) }, [app])

  const create = async () => {
    setBusy(true); setError('')
    try {
      const r = await api.createToken(name.trim() || (app === 'desktop' ? 'Claude Desktop' : 'Claude Code'))
      setToken(r.token); setName('')
      await load()
    } catch (e) { setError((e as ApiError).message) } finally { setBusy(false) }
  }
  const revoke = async (id: number) => {
    if (confirmRevoke !== id) { setConfirmRevoke(id); window.setTimeout(() => setConfirmRevoke((v) => (v === id ? null : v)), 3000); return }
    setConfirmRevoke(null)
    try { await api.revokeToken(id); await load() } catch (e) { setError((e as ApiError).message) }
  }

  const shown = token || 'wgp_PASTE_YOUR_TOKEN'
  const url = info?.mcpUrl || 'http://localhost:8080/mcp'
  const desktopConfig = JSON.stringify({
    mcpServers: {
      'workflow-god': {
        command: 'node',
        args: [info?.bridgePath || '/path/to/Workflow-God/tools/claude-desktop-bridge.mjs'],
        env: { WG_MCP_URL: url, WG_TOKEN: shown },
      },
    },
  }, null, 2)
  const codeCommand = `claude mcp add --transport http workflow-god ${url} --header "Authorization: Bearer ${shown}"`

  return (
    <div className="chat-settings cc">
      <button className="cc-back" onClick={onBack}><Icon.back /> Back to chat</button>
      <div className="eyebrow">No API key needed</div>
      <h3 className="chat-h">Use Claude Desktop or Claude Code</h3>
      <p className="d-hint">
        Work on this design from the Claude app you already use, on your own Claude plan. It gets the same tools as the chat here:
        it edits your draft, and you still review and publish in the designer.
      </p>

      <div className="cc-tabs" role="tablist">
        <button role="tab" aria-selected={app === 'desktop'} className={app === 'desktop' ? 'on' : ''} onClick={() => setApp('desktop')}>Claude Desktop</button>
        <button role="tab" aria-selected={app === 'code'} className={app === 'code' ? 'on' : ''} onClick={() => setApp('code')}>Claude Code</button>
      </div>

      <ol className="cc-steps">
        <li>
          <div className="cc-step-title">Make a personal token</div>
          {token ? (
            <>
              <div className="callout info cc-once"><Icon.lock /> Copy it now: it's shown only once. It's already filled in below.</div>
              <Copyable text={token} label="token" />
            </>
          ) : (
            <div className="d-inline">
              <input className="input d-input" placeholder={app === 'desktop' ? 'Claude Desktop' : 'Claude Code'} maxLength={60}
                value={name} onChange={(e) => setName(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') create() }} aria-label="Token name" />
              <button className="btn primary sm" disabled={busy} onClick={create}>{busy ? <Icon.spinner /> : 'Make token'}</button>
            </div>
          )}
          <p className="d-hint">It lets Claude change your draft as you. It can't publish, and you can revoke it any time.</p>
        </li>

        {app === 'desktop' ? (
          <>
            <li>
              <div className="cc-step-title">Add this to Claude Desktop's config</div>
              <p className="d-hint">In Claude Desktop open <b>Settings → Developer → Edit Config</b>, and add <span className="mono">workflow-god</span> under <span className="mono">mcpServers</span>.</p>
              <Copyable text={desktopConfig} label="Claude Desktop config" />
              {info && !info.bridgeFound && <div className="chat-error"><Icon.alert /> The bridge script isn't at that path on this server. Check the Workflow God folder.</div>}
              <p className="d-hint">Needs Node 18 or newer. If Claude Desktop can't find <span className="mono">node</span>, put its full path from <span className="mono">which node</span> instead.</p>
            </li>
            <li>
              <div className="cc-step-title">Restart Claude Desktop</div>
              <p className="d-hint">Then ask it something like “Add a finance review after technical review, done by Approvers.”</p>
            </li>
          </>
        ) : (
          <>
            <li>
              <div className="cc-step-title">Run this in a terminal</div>
              <Copyable text={codeCommand} label="Claude Code command" />
              <p className="d-hint">Add <span className="mono">--scope user</span> to use it in every project.</p>
            </li>
            <li>
              <div className="cc-step-title">Start Claude Code and ask</div>
              <p className="d-hint">For example “Who can see the budget?” or “Hide legal notes from requesters.” Check it's connected with <span className="mono">/mcp</span>.</p>
            </li>
          </>
        )}
      </ol>

      {error && <div className="chat-error"><Icon.alert /> {error}</div>}

      {info && info.tokens.length > 0 && (
        <div className="cc-tokens">
          <div className="eyebrow">Your tokens</div>
          {info.tokens.map((t) => (
            <div className="cc-token" key={t.id}>
              <div>
                <div className="cc-token-name">{t.name} <span className="mono">…{t.last4}</span></div>
                <div className="d-hint">Made {when(t.createdAt)} · {t.lastUsedAt ? 'last used ' + when(t.lastUsedAt) : 'not used yet'}</div>
              </div>
              <button className={'btn sm ' + (confirmRevoke === t.id ? 'danger' : 'ghost')} onClick={() => revoke(t.id)}>
                {confirmRevoke === t.id ? 'Click to revoke' : 'Revoke'}
              </button>
            </div>
          ))}
        </div>
      )}
    </div>
  )
}
