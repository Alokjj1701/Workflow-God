import { Fragment, ReactNode, useEffect, useRef, useState } from 'react'
import { api, ApiError, AssistantStatus, ChatEntry } from '../api'
import ConnectClaude from './ConnectClaude'
import { Icon, haptic } from '../ui'
import { askFirst } from '../confirm'

const MODEL_NAMES: Record<string, string> = { 'claude-opus-5-5': 'Opus 5.5', 'claude-sonnet-5-5': 'Sonnet 5.5' }
const IDEAS = [
  'Add a finance review after technical review, done by Approvers',
  'Who can see the budget?',
  'Put Priya in Legal as well',
  'Make legal notes required',
]

export const Spark = () => (
  <svg viewBox="0 0 16 16" fill="none" aria-hidden="true" className="spark">
    <path d="M8 1.5c.4 2.9 1.6 4.1 4.5 4.5-2.9.4-4.1 1.6-4.5 4.5C7.6 7.6 6.4 6.4 3.5 6 6.4 5.6 7.6 4.4 8 1.5Z" fill="currentColor" />
    <path d="M12.5 10c.2 1.3.7 1.8 2 2-1.3.2-1.8.7-2 2-.2-1.3-.7-1.8-2-2 1.3-.2 1.8-.7 2-2Z" fill="currentColor" opacity=".6" />
  </svg>
)

/** Just enough Markdown for chat answers: paragraphs, lists, headings, **bold** and `code`. Never raw HTML. */
function Prose({ text }: { text: string }) {
  const inline = (s: string) => s.split(/(\*\*[^*]+\*\*|`[^`]+`)/g).map((p, i) =>
    p.startsWith('**') && p.endsWith('**') && p.length > 4 ? <b key={i}>{p.slice(2, -2)}</b>
      : p.startsWith('`') && p.endsWith('`') && p.length > 2 ? <code key={i}>{p.slice(1, -1)}</code>
        : <Fragment key={i}>{p}</Fragment>)
  const blocks: ReactNode[] = []
  const lines = text.split('\n')
  let list: { ordered: boolean; items: string[] } | null = null
  let para: string[] = []
  const flushPara = () => {
    if (para.length) { blocks.push(<p key={blocks.length}>{inline(para.join(' '))}</p>); para = [] }
  }
  const flushList = () => {
    if (!list) return
    const items = list.items.map((it, i) => <li key={i}>{inline(it)}</li>)
    blocks.push(list.ordered ? <ol key={blocks.length}>{items}</ol> : <ul key={blocks.length}>{items}</ul>)
    list = null
  }
  const flush = () => { flushPara(); flushList() }
  for (const raw of lines) {
    const line = raw.trimEnd()
    const ul = line.match(/^\s*[-*]\s+(.*)$/)
    const ol = line.match(/^\s*\d+[.)]\s+(.*)$/)
    const h = line.match(/^#{1,4}\s+(.*)$/)
    if (!line.trim()) { flush(); continue }
    if (h) { flush(); blocks.push(<p key={blocks.length} className="prose-h">{inline(h[1])}</p>); continue }
    if (ul || ol) {
      flushPara()
      const ordered = !!ol
      if (list && list.ordered !== ordered) flushList()
      if (!list) list = { ordered, items: [] }
      list.items.push((ul || ol)![1])
      continue
    }
    flushList()
    para.push(line.trim())
  }
  flush()
  return <div className="prose">{blocks}</div>
}

export default function AssistantPanel({ onClose, onDraftChanged, onReview }: {
  onClose: () => void
  onDraftChanged: () => void
  onReview: () => void
}) {
  const [status, setStatus] = useState<AssistantStatus | null>(null)
  const [entries, setEntries] = useState<ChatEntry[]>([])
  const [model, setModel] = useState('claude-opus-5-5')
  const [running, setRunning] = useState(false)
  const [input, setInput] = useState('')
  const [error, setError] = useState('')
  const [changedThisRun, setChangedThisRun] = useState(false)
  const [settings, setSettings] = useState(false)
  const [connect, setConnect] = useState(false)
  const [keyInput, setKeyInput] = useState('')
  const [keyBusy, setKeyBusy] = useState(false)
  const [keyError, setKeyError] = useState('')
  const [confirmClear, setConfirmClear] = useState(false)
  const scroller = useRef<HTMLDivElement>(null)
  const box = useRef<HTMLTextAreaElement>(null)
  const stick = useRef(true)

  const loadHistory = () => api.chatHistory().then((h) => { setEntries(h.transcript); setModel(h.model); setRunning(h.running); return h })
  useEffect(() => {
    api.assistantStatus().then((s) => { setStatus(s); setModel(s.model) }).catch((e) => setError(e.message))
    loadHistory().catch(() => {})
  }, [])
  const [streaming, setStreaming] = useState(false)
  // A run started before a reload is still going on the server: follow it until it ends.
  useEffect(() => {
    if (!running || streaming) return
    const id = window.setInterval(() => {
      loadHistory().then((h) => { if (!h.running) onDraftChanged() }).catch(() => {})
    }, 1500)
    return () => window.clearInterval(id)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [running, streaming])

  useEffect(() => {
    const el = scroller.current
    if (el && stick.current && entries.length) el.scrollTop = el.scrollHeight
  }, [entries, error])

  const patchLast = (fn: (e: ChatEntry) => ChatEntry) => setEntries((es) => es.length ? [...es.slice(0, -1), fn(es[es.length - 1])] : es)

  const send = async (text = input) => {
    const t = text.trim()
    if (!t || running) return
    setInput('')
    setError('')
    setChangedThisRun(false)
    setRunning(true)
    setStreaming(true)
    stick.current = true
    setEntries((es) => [...es, { role: 'user', text: t, actions: [] }, { role: 'assistant', text: '', actions: [] }])
    haptic('tap')
    let changed = false
    try {
      await api.sendChat(t, model, (ev) => {
        if (ev.type === 'text') patchLast((e) => ({ ...e, text: e.text + ev.t }))
        else if (ev.type === 'action') {
          patchLast((e) => ({ ...e, actions: [...e.actions, { summary: ev.summary, ok: ev.ok }] }))
          if (ev.changed) { changed = true; setChangedThisRun(true); onDraftChanged() }
        } else if (ev.type === 'error') setError(ev.message)
      })
      haptic(changed ? 'success' : 'tap')
    } catch (e) {
      setError((e as ApiError).message || 'The connection dropped. Your conversation is saved; reload to see where it got to.')
      haptic('warn')
    } finally {
      setStreaming(false)
      setRunning(false)
      if (changed) onDraftChanged()
      box.current?.focus({ preventScroll: true })
    }
  }

  const stop = () => { api.stopChat().catch(() => {}) }

  const saveKey = async () => {
    setKeyBusy(true)
    setKeyError('')
    try {
      const s = await api.saveApiKey(keyInput)
      setStatus(s)
      setKeyInput('')
      setSettings(false)
      haptic('success')
    } catch (e) {
      setKeyError((e as ApiError).message)
      haptic('warn')
    } finally {
      setKeyBusy(false)
    }
  }
  const removeKey = async () => {
    if (!(await askFirst({ title: 'Remove the Claude key?', body: 'Design by chat stops working for you until you add a key again. Your key is deleted from this server; other admins keep theirs.', action: 'Remove key', danger: true }))) return
    try {
      await api.deleteApiKey()
    } catch (e) {
      setKeyError((e as ApiError).message)
      return
    }
    setStatus((s) => s && { ...s, hasKey: false, last4: null, keyAddedAt: null })
    setSettings(false)
  }
  const clear = async () => {
    if (!confirmClear) { setConfirmClear(true); window.setTimeout(() => setConfirmClear(false), 3000); return }
    setConfirmClear(false)
    try { await api.clearChat(); setEntries([]); setError('') } catch (e) { setError((e as ApiError).message) }
  }

  const needsKey = status && !status.hasKey
  const showSettings = settings || needsKey

  return (
    <aside className="chat-panel glass" data-streaming={streaming} aria-label="Ask Claude">
      <header className="chat-head">
        <div className="chat-title"><span className="chat-mark"><Spark /></span> Ask Claude</div>
        <div className="chat-tools">
          {status?.hasKey && (
            <select className="chat-model" value={model} disabled={running} onChange={(e) => setModel(e.target.value)} aria-label="Model">
              {(status.models || []).map((m) => <option key={m} value={m}>{MODEL_NAMES[m] || m}</option>)}
            </select>
          )}
          <button className={'d-icon' + (connect ? ' on' : '')} title="Use Claude Desktop or Claude Code" aria-label="Use Claude Desktop or Claude Code" onClick={() => setConnect((v) => !v)}><Icon.link /></button>
          {status?.hasKey && <button className="d-icon" title="Claude settings" aria-label="Claude settings" onClick={() => { setConnect(false); setSettings((v) => !v) }}><Icon.gear /></button>}
          {entries.length > 0 && !running && (
            <button className={'d-icon' + (confirmClear ? ' danger' : '')} title={confirmClear ? 'Click again to clear' : 'Clear conversation'} aria-label="Clear conversation" onClick={clear}><Icon.trash /></button>
          )}
          <button className="d-icon" title="Close" aria-label="Close" onClick={onClose}><Icon.x /></button>
        </div>
      </header>

      {connect ? (
        <ConnectClaude onBack={() => setConnect(false)} />
      ) : showSettings ? (
        <div className="chat-settings">
          <div className="eyebrow">{needsKey ? 'One-time setup' : 'Your Claude API key'}</div>
          {needsKey && <h3 className="chat-h">Connect your Claude API key</h3>}
          <p className="d-hint">
            Claude works on your draft with your own key, billed to your Claude Console account. Create a key in the Console under
            API keys. It's stored encrypted on this server and never shown again.
          </p>
          {status?.hasKey && <div className="chat-key-now"><Icon.lock /> Key ending <span className="mono">…{status.last4}</span></div>}
          <input className="input d-input mono" type="password" autoComplete="off" spellCheck={false} placeholder="sk-ant-…"
            value={keyInput} onChange={(e) => setKeyInput(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter' && keyInput) saveKey() }} />
          {keyError && <div className="chat-error"><Icon.alert /> {keyError}</div>}
          <div className="d-inline">
            <button className="btn primary sm" disabled={!keyInput.trim() || keyBusy} onClick={saveKey}>
              {keyBusy ? <><Icon.spinner /> Checking…</> : status?.hasKey ? 'Replace key' : 'Save key'}
            </button>
            {status?.hasKey && <button className="btn ghost sm" onClick={() => setSettings(false)}>Cancel</button>}
            {status?.hasKey && <button className="btn danger sm" onClick={removeKey}>Remove key</button>}
          </div>
          <p className="d-hint">The key is checked with the Claude API before it's saved.</p>
          {needsKey && (
            <button className="cc-alt" onClick={() => setConnect(true)}>
              <Icon.link /> <span><b>No API key?</b> Use Claude Desktop or Claude Code instead, on your own Claude plan.</span>
            </button>
          )}
        </div>
      ) : (
        <>
          <div className="chat-scroll" ref={scroller} onScroll={(e) => {
            const el = e.currentTarget
            stick.current = el.scrollHeight - el.scrollTop - el.clientHeight < 60
          }}>
            {!entries.length && (
              <div className="chat-empty">
                <span className="chat-orb"><Spark /></span>
                <h3 className="chat-h">What should change?</h3>
                <p className="d-hint">Describe it in your own words. Claude edits your draft here in the designer; you review and publish it yourself.</p>
                <div className="chat-ideas">
                  {IDEAS.map((i) => <button key={i} className="chat-idea" onClick={() => send(i)}>{i}</button>)}
                </div>
              </div>
            )}
            {entries.map((e, i) => {
              const last = i === entries.length - 1
              return e.role === 'user' ? (
                <div key={i} className="chat-msg user"><div className="bubble">{e.text}</div></div>
              ) : (
                <div key={i} className="chat-msg assistant">
                  {e.actions.length > 0 && (
                    <ul className="chat-actions">
                      {e.actions.map((a, j) => (
                        <li key={j} className={a.ok ? 'ok' : 'bad'}>{a.ok ? <Icon.check /> : <Icon.alert />} {a.summary}</li>
                      ))}
                    </ul>
                  )}
                  {e.text ? <Prose text={e.text} /> : last && running ? <div className="chat-typing"><i /><i /><i /></div> : null}
                </div>
              )
            })}
            {error && <div className="chat-error"><Icon.alert /> {error}</div>}
            {!running && changedThisRun && (
              <div className="chat-cta">
                <span><Icon.check /> Your draft is updated.</span>
                <button className="btn primary sm" onClick={onReview}>Review &amp; publish <Icon.arrow /></button>
              </div>
            )}
          </div>
          <div className="chat-compose">
            <textarea ref={box} rows={1} value={input} placeholder={running ? 'Claude is working…' : 'Ask for a change, or ask a question'}
              onChange={(e) => { setInput(e.target.value); e.currentTarget.style.height = 'auto'; e.currentTarget.style.height = Math.min(e.currentTarget.scrollHeight, 160) + 'px' }}
              onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) { e.preventDefault(); send() } }} />
            {running
              ? <button className="btn danger sm chat-send" onClick={stop}>Stop</button>
              : <button className="btn primary sm chat-send" disabled={!input.trim()} onClick={() => send()} aria-label="Send"><Icon.arrow /></button>}
          </div>
          <div className="chat-foot">Claude can make mistakes. Nothing goes live until you publish.</div>
        </>
      )}
    </aside>
  )
}
