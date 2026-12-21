import { useEffect, useState } from 'react'
import { api, ApiToken } from '../api'
import { Callout, Empty, Icon, Skeleton, ago, fullDate, haptic } from '../ui'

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
    if (!window.confirm(`Revoke "${t.name}"? The system using it stops working with Workflow God at once.`)) return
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
        <h1 className="display">Access tokens</h1>
        <p className="lede">Let another system work with Workflow God. Each token acts as one person, can only do what you tick, and stops on its end date or when you revoke it. Tip: add a person just for the system, such as "erp-bot", so its work is easy to tell apart.</p>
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
        <div className="section-head"><h2 className="h" style={{ fontSize: 22 }}>Tokens</h2></div>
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
    </div>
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
    const t = window.setTimeout(() => api.users({ q: person.trim(), active: true, limit: 6 }).then((r) => setMatches(r.people)).catch(() => setMatches([])), 250)
    return () => window.clearTimeout(t)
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
      <div className="section-head"><h2 className="h" style={{ fontSize: 22 }}>New token</h2></div>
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
