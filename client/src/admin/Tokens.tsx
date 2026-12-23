import { useEffect, useState } from 'react'
import { api, ApiToken, Webhook } from '../api'
import { Callout, Empty, Icon, Skeleton, ago, fullDate, haptic, whileLive } from '../ui'
import { askFirst } from '../confirm'

const SCOPES: [string, string, string][] = [
  ['read', 'Look', 'See cases, tasks, forms, files and notifications'],
  ['start', 'Start cases', 'Start new cases'],
  ['work', 'Work on tasks', 'Take, fill in, submit, send back and comment on tasks'],
  ['admin', 'Admin', "Admin screens' data, reopening and moving cases (admins only)"],
]

// Access tokens let another system (an ERP, a script, a report) call Workflow God as one person.
export default function Tokens() {
  const [tokens, setTokens] = useState<ApiToken[] | null>(null)
  const [error, setError] = useState('')
  const [fresh, setFresh] = useState<{ name: string; token: string } | null>(null)
  const [copied, setCopied] = useState(false)

  const load = () => api.apiTokens().then(setTokens).catch((e) => setError(e.message))
  useEffect(() => { load() }, [])

  const revoke = async (t: ApiToken) => {
    if (!(await askFirst({ title: `Revoke "${t.name}"?`, body: 'The system using it stops working with Workflow God at once. This can\'t be undone.', action: 'Revoke', danger: true }))) return
    try {
      await api.revokeApiToken(t.id)
      haptic('success')
      load()
    } catch (e) {
      setError((e as Error).message)
    }
  }

  return (
    <div className="enter">
      <section className="hero">
        <div className="eyebrow">Admin</div>
        <h1 className="display">Connections</h1>
        <p className="lede">Let other systems work with Workflow God. An access token lets a system act as one person, only for what you tick, until its end date. A webhook tells a system when cases and tasks change. Tip: add a person just for the system, such as "erp-bot", so its work is easy to tell apart.</p>
      </section>
      {error && <Callout kind="error">{error}</Callout>}
      {fresh && (
        <section className="card glass token-fresh" role="status">
          <div className="section-head"><h2 className="h" style={{ fontSize: 20 }}>Copy the token for {fresh.name} now</h2></div>
          <p className="muted small" style={{ marginTop: 0 }}>This is the only time it is shown. Keep it somewhere safe, like the other system's secret settings. Send it as <span className="mono">Authorization: Bearer …</span></p>
          <div className="token-copy">
            <code className="mono">{fresh.token}</code>
            <button className="btn sm" onClick={() => { navigator.clipboard?.writeText(fresh.token); setCopied(true) }}><Icon.copy /> {copied ? 'Copied' : 'Copy'}</button>
            <button className="btn ghost sm" onClick={() => { setFresh(null); setCopied(false) }}>Done</button>
          </div>
        </section>
      )}
      <NewToken onMade={(name, token) => { setFresh({ name, token }); setCopied(false); load() }} />
      <section className="card glass">
        <div className="section-head"><h2 className="h" style={{ fontSize: 22 }}>Access tokens</h2></div>
        {!tokens ? <Skeleton rows={3} /> : tokens.length === 0 ? <Empty title="No access tokens">Make one above when another system needs to work with Workflow God.</Empty> : (
          <div className="grid-scroll"><table className="grid read report-table">
            <caption className="sr-only">Access tokens</caption>
            <thead><tr><th scope="col">Name</th><th scope="col">Acts as</th><th scope="col">May</th><th scope="col">Ends</th><th scope="col">Last used</th><th scope="col"><span className="sr-only">Revoke</span></th></tr></thead>
            <tbody>{tokens.map((t) => (
              <tr key={t.id}>
                <td>{t.name} <span className="mono muted">…{t.last4}</span>{!t.live && <span className="tag warn-tag">ended</span>}</td>
                <td>{t.person}</td>
                <td>{t.scopes.map((s) => SCOPES.find(([k]) => k === s)?.[1] || s).join(', ')}</td>
                <td title={fullDate(t.expiresAt)}>{fullDate(t.expiresAt)}</td>
                <td>{t.lastUsedAt ? ago(t.lastUsedAt) : <span className="muted">Never</span>}</td>
                <td><button className="btn ghost sm" onClick={() => revoke(t)} aria-label={`Revoke ${t.name}`}><Icon.trash /> Revoke</button></td>
              </tr>))}</tbody>
          </table></div>
        )}
      </section>
      <WebhooksSection />
    </div>
  )
}

const EVENT_WORDS: Record<string, string> = {
  'case.started': 'A case starts', 'task.opened': 'A task opens', 'task.submitted': 'A task is submitted', 'task.returned': 'A task is sent back',
  'task.assigned': 'An admin gives a task to someone', 'task.escalated': 'A task stays overdue and is escalated', 'case.completed': 'A case finishes', 'case.rejected': 'A case is rejected', 'case.reopened': 'A case is reopened',
}

function WebhooksSection() {
  const [hooks, setHooks] = useState<Webhook[] | null>(null)
  const [events, setEvents] = useState<string[]>([])
  const [error, setError] = useState('')
  const [fresh, setFresh] = useState<{ name: string; secret: string } | null>(null)
  const [name, setName] = useState('')
  const [url, setUrl] = useState('')
  const [picked, setPicked] = useState<string[]>(['case.started', 'case.completed'])
  const [busy, setBusy] = useState(false)
  const load = () => api.webhooks().then((r) => { setHooks(r.hooks); setEvents(r.events) }).catch((e) => setError(e.message))
  useEffect(() => { load() }, [])

  const add = async () => {
    setBusy(true)
    setError('')
    try {
      const r = await api.createWebhook({ name: name.trim(), url: url.trim(), events: picked })
      setFresh({ name: r.hook.name, secret: r.secret })
      setName('')
      setUrl('')
      haptic('success')
      load()
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }
  const act = async (f: () => Promise<unknown>) => { try { await f(); load() } catch (e) { setError((e as Error).message) } }

  return (
    <section className="card glass" aria-labelledby="hooks-h">
      <div className="section-head"><h2 className="h" id="hooks-h" style={{ fontSize: 22 }}>Webhooks</h2></div>
      <p className="muted small" style={{ marginTop: 0 }}>Each message names the event, the case and the task, but not the answers on a form. It is signed: check the <span className="mono">X-WG-Signature</span> header, an HMAC-SHA256 of <span className="mono">timestamp.body</span> with the secret.</p>
      {error && <Callout kind="error">{error}</Callout>}
      {fresh && (
        <div className="token-fresh" role="status" style={{ marginBottom: 14 }}>
          <p className="small" style={{ marginTop: 0 }}><b>Copy the signing secret for {fresh.name} now.</b> This is the only time it is shown.</p>
          <div className="token-copy">
            <code className="mono">{fresh.secret}</code>
            <button className="btn sm" onClick={() => navigator.clipboard?.writeText(fresh.secret)}><Icon.copy /> Copy</button>
            <button className="btn ghost sm" onClick={() => setFresh(null)}>Done</button>
          </div>
        </div>
      )}
      {hooks && hooks.length > 0 && (
        <ul className="hook-list">
          {hooks.map(({ hook: h, recent }) => (
            <li key={h.id}>
              <div className="row-title">{h.name} {!h.active && <span className="tag warn-tag">off</span>}</div>
              <div className="row-sub mono small">{h.url}</div>
              <div className="row-sub small">{h.events.map((e) => EVENT_WORDS[e] || e).join(', ')}{h.appKey && <> · only {h.appKey}</>}</div>
              {recent.length > 0 && (
                <div className="row-sub small">Last: {recent[0].status === 'SENT' ? 'sent' : recent[0].status === 'FAILED' ? 'failed' : 'waiting to send'} {ago(recent[0].createdAt)}
                  {recent[0].lastError && <> · <span className="hot">{recent[0].lastError}</span></>}</div>
              )}
              <div className="sheet-actions" style={{ justifyContent: 'flex-start' }}>
                <button className="btn ghost sm" onClick={() => act(() => api.testWebhook(h.id))}><Icon.play /> Send a test</button>
                <button className="btn ghost sm" onClick={() => act(() => api.setWebhookActive(h.id, !h.active))}>{h.active ? 'Switch off' : 'Switch on'}</button>
                <button className="btn ghost sm" aria-label={`Remove webhook ${h.name}`} onClick={async () => { if (await askFirst({ title: `Remove "${h.name}"?`, body: 'Workflow God stops sending it updates at once.', action: 'Remove', danger: true })) act(() => api.deleteWebhook(h.id)) }}><Icon.trash /> Remove</button>
              </div>
            </li>
          ))}
        </ul>
      )}
      {hooks && hooks.length === 0 && <p className="muted small">No webhooks yet.</p>}
      <div className="fields two">
        <div className="field"><label htmlFor="h-name">Name</label>
          <input id="h-name" className="input" value={name} maxLength={80} placeholder="The system it tells, e.g. SAP" onChange={(e) => setName(e.target.value)} /></div>
        <div className="field"><label htmlFor="h-url">Address</label>
          <input id="h-url" className="input mono" value={url} placeholder="https://erp.example.com/workflow-god" onChange={(e) => setUrl(e.target.value)} /></div>
      </div>
      <fieldset className="field token-scopes">
        <legend>Tell it when</legend>
        {events.map((e) => (
          <label key={e} className="check-line">
            <input type="checkbox" checked={picked.includes(e)} onChange={(x) => setPicked((p) => x.target.checked ? [...p, e] : p.filter((y) => y !== e))} />
            <span>{EVENT_WORDS[e] || e} <span className="mono muted small">{e}</span></span>
          </label>
        ))}
      </fieldset>
      <div className="sheet-actions">
        <button className="btn primary" disabled={busy || !name.trim() || !url.trim() || picked.length === 0} onClick={add}>{busy ? <Icon.spinner /> : <Icon.link />} Add webhook</button>
      </div>
    </section>
  )
}

function NewToken({ onMade }: { onMade: (name: string, token: string) => void }) {
  const [name, setName] = useState('')
  const [person, setPerson] = useState('')
  const [matches, setMatches] = useState<{ id: string; name: string }[]>([])
  const [scopes, setScopes] = useState<string[]>(['read'])
  const [days, setDays] = useState(90)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    if (person.trim().length < 2) { setMatches([]); return }
    const live = { current: true }
    const t = window.setTimeout(() => api.users({ q: person.trim(), active: true, limit: 6 }).then(whileLive(live, (r) => setMatches(r.people))).catch(whileLive(live, () => setMatches([]))), 250)
    return () => { live.current = false; window.clearTimeout(t) }
  }, [person])

  const make = async () => {
    setBusy(true)
    setError('')
    try {
      const r = await api.createApiToken({ person: person.trim(), name: name.trim(), scopes, days })
      haptic('success')
      onMade(r.info.name, r.token)
      setName('')
      setPerson('')
      setScopes(['read'])
    } catch (e) {
      haptic('warn')
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="card glass">
      <div className="section-head"><h2 className="h" style={{ fontSize: 22 }}>New access token</h2></div>
      <div className="fields two">
        <div className="field"><label htmlFor="t-name">Name</label>
          <input id="t-name" className="input" value={name} maxLength={80} placeholder="The system that will use it, e.g. SAP vendor sync" onChange={(e) => setName(e.target.value)} /></div>
        <div className="field"><label htmlFor="t-person">Acts as</label>
          <input id="t-person" className="input" value={person} placeholder="Name or login" onChange={(e) => setPerson(e.target.value)} />
          {matches.length > 0 && (
            <div className="assign-matches">
              {matches.map((m) => <button key={m.id} type="button" className={'chip-btn' + (person === m.id ? ' on' : '')} aria-pressed={person === m.id} onClick={() => setPerson(m.id)}>{m.name} <span className="mono muted">{m.id}</span></button>)}
            </div>
          )}
        </div>
      </div>
      <fieldset className="field token-scopes">
        <legend>It may</legend>
        {SCOPES.map(([k, l, d]) => (
          <label key={k} className="check-line">
            <input type="checkbox" checked={scopes.includes(k)} onChange={(e) => setScopes((s) => e.target.checked ? [...s, k] : s.filter((x) => x !== k))} />
            <span><b>{l}</b> <span className="muted small">{d}</span></span>
          </label>
        ))}
      </fieldset>
      <div className="field"><label htmlFor="t-days">Ends after</label>
        <select id="t-days" className="input" value={days} onChange={(e) => setDays(Number(e.target.value))}>
          {[7, 30, 90, 180, 365].map((d) => <option key={d} value={d}>{d} days</option>)}
        </select></div>
      {error && <div className="field-error" role="alert"><Icon.alert />{error}</div>}
      <div className="sheet-actions">
        <button className="btn primary" disabled={busy || !name.trim() || !person.trim() || scopes.length === 0} onClick={make}>{busy ? <Icon.spinner /> : <Icon.lock />} Make token</button>
      </div>
    </section>
  )
}
